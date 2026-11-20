(ns relay.edit
  "A role that edits your files: the :edit grant and the file-writing
  tool, beside relay.files (whose :files grant only moves).

  The operator grants a role folders whose files it may change, each a
  :house mount she marked trusted or inside one (trust-problem):

    :house {:mounts [{:path \"/Users/you/Documents/Finance\" :trusted true}]}
    :grants {\"books\" {:shell true :edit [\"/Users/you/Documents/Finance\"]}}

  The role works on a copy in the shell's scratch directory (relay.repl,
  sh) and then gives that file to the tool, with the path it belongs at.
  relay's own code, on the host, writes it: the model never touches the
  disk, and neither does the container. A write makes a new file or
  replaces one, with CSV, xlsx or ODS content. It needs no press, since
  everything about it is kept: before replacing, relay keeps the old
  bytes in the data directory, the log records the write with a number and
  a fingerprint of the file before and after (as moves do), and `relay
  undo <number>` restores the original exactly (its bytes, permissions and
  extended attributes such as Finder tags), or refuses and says why
  when the file changed since.

  This namespace decides, and reads and changes the disk one step at a
  time; relay.edits runs a call under the files lock and records it.

  The walls, kept here rather than asked of the model:

  - Split by task (reads-outside-problem). A role with :edit never reads
    outside text, so its sessions are never contaminated and a write needs
    no extra rule: relay.edn is refused when such a role has the web, a
    mail or calendar source, a tool whose results are outside text, or
    other roles' writing (dead letters, roles it may add, the daily
    note). It works in a shell of its own (relay.shell: one container,
    REPL and scratch directory per :edit role, mounting only the trusted
    mounts), so no other role's reading, and no untrusted mount, reaches
    it. A role that needs an answer from outside
    text asks another role. As a backstop, a write is refused outright
    when the session or the role's own scratch directory holds outside
    text.
  - Every :edit folder is a :house mount marked :trusted or inside one
    (trust-problem), since the grant alone doesn't say a folder holds only
    what the operator wrote.
  - A folder is never, never holds and never sits in a secret, the home
    directory, relay's data directory or the data volume (the checks of
    relay.files). Every path is taken as its real path, with links
    resolved, and must lie inside a granted folder, never be the folder.
  - The target is a plain file or nothing: never a symbolic link, a folder
    or anything else, and its folder must exist already. Its name ends in
    .csv, .xlsx or .ods and its bytes are a spreadsheet of that kind
    (content-problem), so a role cannot use the tool to write a script
    or a dotfile.
  - Only bytes from /scratch are written, read by relay with the runner.
  - The write is atomic: a temporary file beside the target is renamed over
    it, so a stop leaves the old file or the new one. A new file is
    linked into place, so it never overwrites what appeared meanwhile."
  (:require [babashka.fs :as fs]
            [clojure.edn]
            [clojure.string :as str]
            [babashka.process :as proc]
            [relay.files :as files]
            [relay.provenance :as provenance]
            [relay.shell :as shell])
  (:import (java.nio ByteBuffer)
           (java.nio.channels FileChannel)
           (java.nio.charset CharacterCodingException CodingErrorAction StandardCharsets)
           (java.nio.file CopyOption Files LinkOption OpenOption StandardCopyOption StandardOpenOption)
           (java.nio.file.attribute FileAttribute PosixFilePermission UserDefinedFileAttributeView)
           (java.util Base64)
           (java.security MessageDigest)))

;; --- pure: the grant

(def extensions
  "What a write may make or replace, by the target's extension."
  #{"csv" "xlsx" "ods"})

(def max-bytes shell/max-file-bytes)

(defn grant-problem
  "What is wrong with a role's :edit grant as written, or nil."
  [role folders]
  (cond
    (not (and (vector? folders) (seq folders)))
    (str "Role " role " has :edit " (pr-str folders) " in relay.edn; it is a vector of the folders whose"
         " files it may change, such as [\"/Users/you/Documents/Finance\"].")
    (some files/path-problem folders)
    (let [r (first (filter files/path-problem folders))]
      (str "Role " role " cannot edit in " (pr-str r) ": " (files/path-problem r) "."))
    (not (apply distinct? folders))
    (str "Role " role " names a folder twice in :edit.")))

(defn folders [config role] (:edit (get-in config [:grants role])))

(defn edit-roles
  "The roles granted :edit, sorted."
  [config]
  (vec (sort (for [[r g] (when (map? (:grants config)) (:grants config)) :when (and (map? g) (contains? g :edit))] r))))

;; --- pure: split by task

(defn- outside-tool?
  "Whether a tool's results can be outside text: its labels say so, or it
  sends what the model chose out (egress), which only a public role has."
  [{:keys [labels class]}]
  (or (= :egress class) (boolean (some #{provenance/contaminated} labels))))

(defn reads-outside-problem
  "Why `role` can read outside text, as the reason relay refuses :edit for
  it, or nil when it cannot. Outside text is what a stranger could have
  written: the web, mail, a connection or MCP tool whose results are
  outside text (a tool's :labels say so), a calendar or other source
  routed to the role, an untrusted shell mount, and what other roles
  wrote that may carry it (dead letters, roles it may add, the daily
  note). An untrusted shell mount is not one: a role with :edit has a
  house of its own that mounts only the trusted mounts
  (relay.shell/house-mounts). Pure, a function of the settings
  alone."
  [config role]
  (let [g (get-in config [:grants role])
        tool-problem (first (for [t (distinct (when (sequential? (:tools g)) (:tools g)))
                                  :let [spec (get-in config [:tools t])]
                                  :when (and spec (outside-tool? spec))]
                              (str "it is granted " t ", a tool whose results are outside text")))
        source-problem (first (for [[n src] (when (map? (:ingest config)) (sort-by (comp str key) (:ingest config)))
                                    :when (and (map? src) (= role (:to src)))]
                                (str "the :ingest source " n " (" (some-> (:kind src) name) ") sends it what outsiders wrote")))
        ]
    (cond
      tool-problem tool-problem
      source-problem source-problem
      (= role (:dead-letter-handler config))
      "it is the :dead-letter-handler, and dead letters quote other roles' memos, which may carry outside text"
      (:may-add g)
      "it may add roles, and so reads what other roles wrote, which may carry outside text"
      (= role (get-in config [:daily-note :role]))
      "it writes the daily note, which collects what came from outside"
      :else nil)))

(defn- untrusted-mount-over
  "The untrusted :house mount that covers `f` (it is the mount or inside
  it) or sits inside it, or nil. `f` is a folder the role's house mounts:
  an :edit folder says that everything in it is the operator's own, and
  a trusted mount says the same, while a mount not marked :trusted says
  it may hold what a stranger wrote; the settings cannot say both of one
  place."
  [config f]
  (first (for [m (shell/house-mounts config shell/shared)
               :when (not (shell/mount-trusted? m))
               :let [p (shell/mount-path m)]
               :when (and (string? p) (or (files/under? f p) (files/under? p f)))]
           p)))

(defn- house-paths
  "Every path the house of `role` mounts, as written: every trusted :house
  mount, which holds its :edit folders."
  [config role]
  (map shell/mount-path (shell/house-mounts config (shell/house-of config role))))

(defn real-overlap-problem
  "Why a folder an :edit role's house mounts, as the disk has it, is or
  holds or sits in an untrusted :house mount, or nil. The check on the
  paths as written (split-problem) misses another spelling of one place:
  a symbolic link, or other letter case on a case-insensitive disk. This
  one compares files, so neither gets past it. Edge: it reads the disk.
  Folders that do not exist are left to the checks that name them."
  [config]
  (let [untrusted (for [m (shell/house-mounts config shell/shared)
                        :when (and (not (shell/mount-trusted? m)) (string? (shell/mount-path m)))]
                    (shell/mount-path m))]
    (first (for [role (edit-roles config)
                 :when (true? (get-in config [:grants role :shell]))
                 f (distinct (concat (shell/edit-folders config role) (house-paths config role)))
                 u untrusted
                 :when (shell/same-place-overlap? f u)]
             (str "Role " role " cannot have :edit: its house mounts " f " and the :house mount " u
                  " is not marked :trusted, yet on the disk one is the same place as the other or"
                  " holds it (a link, or other letter case), so what is there may be outside text.")))))

(defn roots-problem
  "The first :edit folder in relay.edn that may not be one, as a sentence,
  or nil. `where` has the real :home and :data-dir. Edge: it reads the
  disk, for the places a folder is the same as an untrusted mount."
  [config where]
  (or (first (for [[role g] (sort-by key (:grants config))
                   r (:edit g)
                   :let [why (files/root-problem r where)]
                   :when why]
               (str "Role " role " cannot edit in " r ": " why ".")))
      (real-overlap-problem config)))

(defn- within? [a b] (or (= a b) (str/starts-with? a (str b "/"))))

(defn trust-problem
  "The first :edit folder that is not one of the operator's trusted
  :house mounts or inside one, as a sentence, or nil. Pure. Granting :edit
  doesn't by itself say a folder holds only what the operator wrote; she
  says that once, on purpose, by marking it :trusted (Kira, 2026-11-20).
  So a slip such as :edit on a Downloads or a shared folder is refused
  rather than read as hers."
  [config]
  (let [ms (let [h (:house config) m (when (map? h) (:mounts h))] (if (sequential? m) m []))
        trusted (keep #(when (shell/mount-trusted? %) (shell/mount-path %)) ms)]
    (first (for [role (edit-roles config)
                 f (shell/edit-folders config role)
                 :when (not-any? #(within? f %) trusted)]
             (str "Role " role " cannot edit in " f ": it isn't one of your trusted folders. relay lets a role"
                  " edit only where everything reads as your own words, so add {:path \"" f "\" :trusted true}"
                  " to :house :mounts, and only if " f " holds nothing someone else wrote, such as downloads"
                  " or a shared folder.")))))

(defn split-problem
  "The first reason in relay.edn that a role granted :edit may not have it,
  as a sentence, or nil. Pure. The property it keeps: no session that can
  run in an :edit role's shell can hold outside text, so a write never
  needs a rule about it. That covers the role's own grants and its
  folders. Its shell is its own (relay.shell/house-of), so what other
  roles with the shell read, and the house's untrusted mounts, never
  reach it."
  [config]
  (or (trust-problem config)
    (first (for [role (edit-roles config)
                 :let [g (get-in config [:grants role])
                       why (cond
                             (:public g) (str "it is :public, and file names and contents are your private data")
                             (not (true? (:shell g)))
                             "it has no :shell, and the file-writing tool takes files made in the shell's scratch directory"
                             :else (or (reads-outside-problem config role)
                                       (some (fn [f]
                                               (when-let [m (untrusted-mount-over config f)]
                                                 (str "its house mounts " f " and the :house mount " m " are the same place or one is"
                                                      " inside the other, and the mount is not marked :trusted, so what is there may be"
                                                      " outside text")))
                                             (house-paths config role))))]
                 :when why]
             (str "Role " role " cannot have :edit: " why ". A role that edits your files never reads outside"
                  " text. Its shell is its own and mounts only your trusted mounts, so"
                  " another role's reading cannot reach it. Don't mark a folder :trusted to get past this:"
                  " trusted means it holds only what you wrote, and a stranger's file there would reach the"
                  " editing role as your own words.")))))

;; --- pure: a target and its content

(defn extension [p]
  (some-> (re-find #"\.([A-Za-z0-9]+)$" (str p)) second str/lower-case))

(def ^:private zip-magic [0x50 0x4b 0x03 0x04])

(defn content-problem
  "Why `bytes` cannot be the content of a file named `p`, or nil: an xlsx
  or ODS is a zip archive, and a CSV is UTF-8 text with no NUL."
  [p ^bytes bytes]
  (let [ext (extension p)]
    (cond
      (not (contains? extensions ext)) (str "relay edits only " (str/join ", " (map #(str "." %) (sort extensions)))
                                            " files")
      (zero? (alength bytes)) "it is empty"
      (> (alength bytes) max-bytes) (str "it is more than " max-bytes " bytes")
      (#{"xlsx" "ods"} ext)
      (when-not (and (>= (alength bytes) 4) (= zip-magic (mapv #(bit-and % 0xff) (take 4 bytes))))
        (str "it is not a ." ext " file (a zip archive)"))
      :else
      (or (when (some zero? bytes) "it has a NUL byte, so it is not text")
          (try (-> (.newDecoder StandardCharsets/UTF_8)
                   (.onMalformedInput CodingErrorAction/REPORT)
                   (.onUnmappableCharacter CodingErrorAction/REPORT)
                   (.decode (ByteBuffer/wrap bytes)))
               nil
               (catch CharacterCodingException _ "it is not UTF-8 text"))))))

(defn scratch-path-problem
  "Why `p` cannot name a file in scratch, as written, or nil."
  [p]
  (cond
    (not (and (string? p) (not (str/blank? p)))) "it is not a path"
    (re-find #"[\u0000-\u001f\u007f]" p) "it has a control character"
    (not (str/starts-with? p (str shell/scratch "/"))) (str "it is not under " shell/scratch)
    (> (count p) 4096) "it is too long"))

(defn target-problem
  "Why the write may not be made to the target, or nil. `t` is what the
  edge found (probe-target): :kind of what is at the path without
  following a link (nil when nothing is), :real (the real path of its
  folder plus its name, nil when the folder does not exist),
  :parent-kind. `roots` are the real paths of the granted folders."
  [{:keys [kind real parent-kind]} roots]
  (cond
    (nil? real) "the folder it is in does not exist; relay does not make folders"
    (not= "dir" parent-kind) "the folder it is in is not a folder"
    (some #(= real %) roots) "it is one of the folders you may edit in"
    (not (some #(files/under? real %) roots)) "it is not inside a folder you may edit in"
    (= "link" kind) "it is a symbolic link, and relay never writes through a link"
    (and kind (not= "file" kind)) "it is not a plain file"))

(defn write-problem
  "Every reason a write of `bytes` to `to` may not be made, as the first
  sentence, or nil: the checks that need no disk but the probe `t`."
  [to bytes t roots]
  (or (some->> (files/path-problem to) (str "the path: "))
      (when (and (string? to) (re-find #"[\p{Cf}\p{Co}\p{Cn}\p{Zl}\p{Zp}]" to))
        "the path: it has an invisible or direction-changing character")
      (let [why (content-problem to bytes)] (when why (str "the file: " why)))
      (target-problem t roots)))

;; --- pure: undo

(defn undo-problem
  "Why call `c` cannot be undone, with what to do about it, or nil. `w` is
  what the edge found now: :kind and :fingerprint at the target, :real of
  it, and :backup (the fingerprint of the kept original, or nil)."
  [{:keys [target after before existed status undone] :as c} {:keys [kind fingerprint real backup xattrs-unreadable]} again]
  (cond
    (not= :written status)
    (if (= :writing status)
      (str "relay stopped while it made write " (:id c) ", so the log does not say what it did. Check "
           target " by hand.")
      (str "Write " (:id c) " did not happen, so there is nothing to undo."))
    undone (str "Write " (:id c) " is already undone.")
    (nil? kind) (str "Nothing is at " target " any more, so write " (:id c) " cannot be undone. Put the file"
                     " back by hand if you want it.")
    (not= "file" kind) (str target " is not a plain file now, so relay leaves it alone.")
    (not= real target) (str target " is not where it was (it is " real "), so relay leaves it alone.")
    (not= after fingerprint) (str target " has changed since write " (:id c) " wrote it. Keep your edits"
                                  " by copying the file, then restore the older one yourself; relay will"
                                  " not overwrite what you changed.")
    (and existed (not= before backup)) (str "The kept original of " target " is missing or changed in the data"
                                            " directory, so " again " cannot restore it.")
    ;; relay keeps the extended attributes exact, and says when it cannot
    ;; (relay#358): never a quiet undo that drops Finder tags.
    (and existed xattrs-unreadable) (str "The extended attributes kept with the original of " target " (Finder tags,"
                                         " comments) are in the data directory but cannot be read, so " again
                                         " would not put them back. Nothing was changed.")))

(defn loss-notes
  "Lines for the operator about what a write or an undo of a file could not
  keep: `lost-xattrs`, the names of the extended attributes it could not
  set (the few the system keeps for itself aside), and `acl`, the entries
  of an access control list the replaced file had, which relay does not
  restore (it keeps bytes, permissions and extended attributes exact).
  [] when nothing was lost. Pure."
  [{:keys [lost-xattrs acl]}]
  (vec (concat
        (when (seq lost-xattrs)
          [(str "The file no longer has these extended attributes, which relay could not put back: "
                (str/join ", " (sort lost-xattrs)) ". Finder tags and comments are kept this way.")])
        (when (seq acl)
          [(str "The file had an access control list (ACL), which relay does not restore, so the file now has none: "
                (str/join "; " acl) ". Set it again by hand if it matters.")]))))

(defn undo-action
  "What undoing does, given that undo-problem is nil: :restore the kept
  original, or :remove a file the write made."
  [{:keys [existed]}]
  (if existed :restore :remove))

;; --- pure: what the operator and the role are told

(defn tool-description [roots]
  (str "Write a file you made in " shell/scratch " into the folders whose files you may change: "
       (str/join ", " roots) ". Give from (the file in " shell/scratch ") and to (the full path it belongs at,"
       " ending in .csv, .xlsx or .ods, in a folder that exists). It makes a new file or replaces the one"
       " there; relay keeps the old file first, and the operator can undo the write with relay undo."
       " Work on a copy: read the file from its place, change it in the REPL, save it in " shell/scratch
       ", and write it back. For an xlsx change cells with POI or docjure (and an ODS with odfdom) so"
       " formulas, formatting and the other sheets stay, and make the formulas recalculate before you save."
       " You cannot write while you or the shell hold anything from outside."))

(defn written-text [id to existed fp & [notes]]
  (str (if existed "Replaced " "Wrote a new ") to " (" (:size fp) " bytes). This is write " id
       "; the operator can undo it with relay undo " id ". The old version is kept."
       (when (seq notes) (str "\nNot kept: " (str/join " " notes)))))

(defn call-lines
  "relay edits: each write, newest last, each followed by what it could not
  keep (`notes-of` gives the note lines of a write by its number)."
  [calls zone & [notes-of]]
  (if (empty? calls)
    ["No files have been written."]
    (mapcat
     (fn [{:keys [id actor at target existed status undone why]}]
       (let [stamp (.format (java.time.format.DateTimeFormatter/ofPattern "yyyy-MM-dd HH:mm")
                            (.atZone ^java.time.Instant at zone))]
         (cons (str "Write " id ", " stamp ", by " actor ": "
                    (case status
                      :writing "relay stopped before it recorded what it did; check by hand"
                      :failed (str "failed: " why)
                      :written (str (if existed "replaced " "made ") target (when undone ", undone")))
                    (when (= :writing status) (str " (" target ")"))
                    ".")
               (map #(str "  Not kept: " %) (when notes-of (notes-of id))))))
     calls)))

;; --- the edges: what is on the disk

(def ^:private no-follow (into-array LinkOption [LinkOption/NOFOLLOW_LINKS]))

(defn sha256-bytes [^bytes b]
  (apply str (map #(format "%02x" (bit-and % 0xff)) (.digest (MessageDigest/getInstance "SHA-256") b))))

(defn fingerprint-bytes
  "A file's fingerprint as relay.files makes one, from its bytes."
  [^bytes b]
  {:kind "file" :size (alength b) :sha256 (sha256-bytes b)})

(defn read-file-bytes
  "The bytes of the plain file at `p`, or nil when it is not one or is
  larger than max-bytes."
  [p]
  (when (and (= "file" (files/kind p)) (<= (Files/size (fs/path p)) max-bytes))
    (Files/readAllBytes (fs/path p))))

(defn probe-target
  "What target-problem needs about `p`."
  [p]
  (let [parent (subs p 0 (max 1 (str/last-index-of p "/")))
        parent-real (try (str (fs/real-path parent)) (catch java.io.IOException _ nil))]
    {:kind (files/kind p)
     :parent-kind (when parent-real (files/kind parent-real))
     :real (when parent-real
             (str (if (= "/" parent-real) "" parent-real) "/" (subs p (inc (str/last-index-of p "/")))))}))

(declare read-kept-xattrs)

(defn world-now
  "What undo-problem needs, from the disk now. `backup` is the path of the
  kept original."
  [{:keys [target]} backup]
  (let [probe (probe-target target)
        b (when (and backup (fs/exists? backup)) (try (Files/readAllBytes (fs/path backup)) (catch java.io.IOException _ nil)))]
    {:kind (:kind probe)
     :real (:real probe)
     :fingerprint (when (= "file" (:kind probe)) (some-> (read-file-bytes target) fingerprint-bytes))
     :backup (some-> b fingerprint-bytes)
     :xattrs-unreadable (and backup (nil? (read-kept-xattrs backup)))}))

(defn- force-dir! [dir]
  (when-let [ch (try (FileChannel/open (fs/path dir) (into-array OpenOption [StandardOpenOption/READ]))
                     (catch Exception _ nil))]
    (with-open [ch ch] (.force ch true))))

(defn write-bytes-durably!
  "Writes `bytes` to a new file at `p` (which must not exist), forced to
  storage, with `perms` (a set of PosixFilePermission, or nil for the
  default)."
  [p ^bytes bytes perms]
  (let [attrs (into-array FileAttribute
                          (when perms [(java.nio.file.attribute.PosixFilePermissions/asFileAttribute perms)]))]
    (with-open [ch (FileChannel/open (fs/path p)
                                     (java.util.HashSet. [StandardOpenOption/CREATE_NEW StandardOpenOption/WRITE])
                                     attrs)]
      (let [buf (ByteBuffer/wrap bytes)]
        (while (.hasRemaining buf) (.write ch buf))
        (.force ch true)))))

(defn permissions [p]
  (try (Files/getPosixFilePermissions (fs/path p) no-follow) (catch Exception _ nil)))

(defn- parent-of [p] (subs p 0 (max 1 (str/last-index-of p "/"))))

(defn temp-name [real id]
  (str (parent-of real) "/." (subs real (inc (str/last-index-of real "/"))) ".relay-" id ".tmp"))

(defn- xattr-view [p]
  (Files/getFileAttributeView (fs/path p) UserDefinedFileAttributeView (into-array LinkOption [LinkOption/NOFOLLOW_LINKS])))

(defn read-xattrs
  "The extended attributes of the file at `p` (Finder tags and comments,
  where it was downloaded from) as {name base64}, {} when there are none
  or the disk keeps none."
  [p]
  (try (let [v (xattr-view p)]
         (into (sorted-map)
               (for [n (.list v)
                     :let [b (ByteBuffer/allocate (.size v n))]]
                 (do (.read v n b)
                     [n (.encodeToString (Base64/getEncoder) (.array b))]))))
       (catch Exception _ {})))

(def system-xattrs
  "Extended attributes the system keeps for itself and may refuse to set,
  so not setting one is not a loss to tell the operator about."
  #{"com.apple.provenance"})

(defn set-xattrs!
  "Puts `attrs` ({name base64}) on the file at `p`. Returns the names it
  could not set, [] when all were set: an attribute the disk or the system
  refuses is left out, as the few that are the system's own are quietly,
  and the caller tells the operator (loss-notes)."
  [p attrs]
  (if (empty? attrs)
    []
    (let [v (try (xattr-view p) (catch Exception _ nil))]
      (vec (for [[n b64] attrs
                 :let [ok (and v (try (.write v n (ByteBuffer/wrap (.decode (Base64/getDecoder) ^String b64))) true
                                      (catch Exception _ false)))]
                 :when (and (not ok) (not (system-xattrs n)))]
             n)))))

(defn read-acl
  "The entries of the access control list on the file at `p`, as `ls -e`
  shows them, [] when it has none or the disk keeps none. relay does not
  keep or restore ACLs; this is what it tells the operator was dropped."
  [p]
  (try
    (let [{:keys [exit out]} (proc/sh ["/bin/ls" "-lde" "--" p])
          {exit2 :exit out2 :out} (if (zero? exit) {:exit exit :out out} (proc/sh ["/bin/ls" "-ld" "--" p]))
          lines (str/split-lines (str (if (zero? exit) out out2)))
          mode (first (str/split (str (first lines)) #"\s+"))
          entries (vec (keep #(second (re-find #"^\s+\d+: (.*)$" %)) (rest lines)))]
      (cond (seq entries) entries
            (and (or (zero? exit) (zero? exit2)) (str/ends-with? (str mode) "+")) ["an ACL that could not be listed"]
            :else []))
    (catch Exception _ [])))

(defn keep-backup!
  "Keeps `bytes` at `backup`, with the file's extended attributes `attrs`
  and the entries of its ACL `acl` beside it, and the bytes written beside
  it at `written`, so a write can be undone and its undo can be redone.
  The ACL is kept as text, only to tell the operator what undo cannot
  restore."
  [backup bytes written new-bytes & [attrs acl]]
  (fs/create-dirs (fs/parent backup))
  (when bytes (write-bytes-durably! backup bytes nil))
  (when (and bytes (seq attrs))
    (write-bytes-durably! (str backup ".xattrs") (.getBytes (pr-str (into {} attrs)) "UTF-8") nil))
  (when (and bytes (seq acl))
    (write-bytes-durably! (str backup ".acl") (.getBytes (str/join "\n" acl) "UTF-8") nil))
  (write-bytes-durably! written new-bytes nil)
  (force-dir! (fs/parent backup)))

(defn read-kept-xattrs
  "The extended attributes kept beside the original at `backup`: {} when
  none were kept, nil when they were kept but cannot be read, so an undo
  never quietly restores without them."
  [backup]
  (let [p (str backup ".xattrs")]
    (if (fs/exists? p)
      (try (let [m (clojure.edn/read-string (String. (Files/readAllBytes (fs/path p)) "UTF-8"))]
             (when (map? m) m))
           (catch Exception _ nil))
      {})))

(defn read-kept-acl
  "The ACL entries kept beside the original at `backup`, [] when none."
  [backup]
  (let [p (str backup ".acl")]
    (if (fs/exists? p)
      (try (vec (str/split-lines (String. (Files/readAllBytes (fs/path p)) "UTF-8")))
           (catch Exception _ []))
      [])))

(defn replace-file!
  "Puts `bytes` at `real`, a plain file, by renaming a temporary file over
  it, so a stop leaves the old file or the new one. The new file keeps the
  old one's permissions and extended attributes, or `attrs` when given
  (undo puts back the ones it kept). Returns what it could not keep:
  {:lost-xattrs [names] :acl [entries of the ACL the replaced file had]}."
  [real ^bytes bytes id & [attrs]]
  (let [tmp (temp-name real id)
        perms (permissions real)
        attrs (or attrs (read-xattrs real))
        acl (read-acl real)]
    (try (write-bytes-durably! tmp bytes perms)
         (let [lost (set-xattrs! tmp attrs)]
           (Files/move (fs/path tmp) (fs/path real) (into-array CopyOption [StandardCopyOption/ATOMIC_MOVE]))
           (force-dir! (parent-of real))
           {:lost-xattrs lost :acl acl})
         (catch Throwable e
           (fs/delete-if-exists tmp)
           (throw e)))))

(defn create-file!
  "Makes a new plain file at `real` with `bytes`. It is linked into place,
  so something that appeared there meanwhile is never overwritten."
  [real ^bytes bytes id]
  (let [tmp (temp-name real id)]
    (try (write-bytes-durably! tmp bytes nil)
         (Files/createLink (fs/path real) (fs/path tmp))
         (fs/delete-if-exists tmp)
         (force-dir! (parent-of real))
         (catch Throwable e
           (fs/delete-if-exists tmp)
           (throw e)))))

(defn remove-file!
  "Removes the plain file at `real` that a write made."
  [real]
  (Files/delete (fs/path real))
  (force-dir! (parent-of real)))

(defn why-failed [^Throwable e]
  (cond (instance? java.nio.file.FileAlreadyExistsException e) "something appeared at the target"
        (str/includes? (.getName (class e)) "AccessDenied") "relay may not write there"
        :else (or (ex-message e) (str (class e)))))
