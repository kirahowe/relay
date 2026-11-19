(ns relay.edit
  "A role that edits your files: the :edit grant and the file-writing
  tool, beside relay.files (whose :files grant only moves).

  The operator grants a role folders whose files it may change:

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
    mail or calendar source, a tool whose results are outside text, an
    untrusted shell mount, or other roles' writing (dead letters, roles
    it may add, the daily note). A role that needs an answer from outside
    text asks another role. As a backstop, a write is refused outright
    when the session or the scratch directory holds outside text.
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

(defn roots-problem
  "The first :edit folder in relay.edn that may not be one, as a sentence,
  or nil. `where` has the real :home and :data-dir."
  [config where]
  (first (for [[role g] (sort-by key (:grants config))
               r (:edit g)
               :let [why (files/root-problem r where)]
               :when why]
           (str "Role " role " cannot edit in " r ": " why "."))))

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
  note). Pure, a function of the settings alone."
  [config role]
  (let [g (get-in config [:grants role])
        tool-problem (first (for [t (distinct (when (sequential? (:tools g)) (:tools g)))
                                  :let [spec (get-in config [:tools t])]
                                  :when (and spec (outside-tool? spec))]
                              (str "it is granted " t ", a tool whose results are outside text")))
        source-problem (first (for [[n src] (when (map? (:ingest config)) (sort-by (comp str key) (:ingest config)))
                                    :when (and (map? src) (= role (:to src)))]
                                (str "the :ingest source " n " (" (some-> (:kind src) name) ") sends it what outsiders wrote")))
        untrusted (seq (for [m (let [ms (:mounts (when (map? (:house config)) (:house config)))] (when (sequential? ms) ms)) :when (not (shell/mount-trusted? m))] (shell/mount-path m)))]
    (cond
      tool-problem tool-problem
      source-problem source-problem
      (and (true? (:shell g)) untrusted)
      (str "its shell has " (str/join ", " untrusted) " mounted without :trusted true, so what it reads there"
           " may be outside text")
      (= role (:dead-letter-handler config))
      "it is the :dead-letter-handler, and dead letters quote other roles' memos, which may carry outside text"
      (:may-add g)
      "it may add roles, and so reads what other roles wrote, which may carry outside text"
      (= role (get-in config [:daily-note :role]))
      "it writes the daily note, which collects what came from outside"
      :else nil)))

(defn- shell-roles
  "The roles with the shell, sorted. They share one container, one REPL and
  one scratch directory (relay.shell), so what one of them reads there can
  be in what another is handed."
  [config]
  (vec (sort (for [[r g] (when (map? (:grants config)) (:grants config)) :when (and (map? g) (true? (:shell g))) :when (string? r)] r))))

(defn- sibling-problem
  "Why another role with the shell, which shares the container and the
  scratch directory with `role`, can taint what `role` is handed, or nil."
  [config role]
  (first (for [other (shell-roles config)
               :when (not= other role)
               :let [why (reads-outside-problem config other)]
               :when why]
           (str "role " other " shares its shell (one container, one REPL and one scratch directory for every"
                " role with :shell), and " other " can read outside text: " why))))

(defn split-problem
  "The first reason in relay.edn that a role granted :edit may not have it,
  as a sentence, or nil. Pure. The property it keeps: no session that can
  run in an :edit role's shell can hold outside text, so a write never
  needs a rule about it. That covers the role's own grants, every other
  role with the shell, and the house's mounts, which every shell role
  shares."
  [config]
  (first (for [role (edit-roles config)
               :let [g (get-in config [:grants role])
                     why (cond
                           (:public g) (str "it is :public, and file names and contents are your private data")
                           (not (true? (:shell g)))
                           "it has no :shell, and the file-writing tool takes files made in the shell's scratch directory"
                           :else (or (reads-outside-problem config role) (sibling-problem config role)))]
               :when why]
           (str "Role " role " cannot have :edit: " why ". A role that edits your files never reads outside"
                " text, and neither does a role whose shell it shares. Mounts and the shell are the house's, so"
                " the fix is to take the untrusted mount out, or to take :shell from the role that reads outside"
                " text. Don't mark a folder :trusted to get past this: trusted means it holds only what you"
                " wrote, and a stranger's file there would reach the editing role as your own words."))))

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
  [{:keys [target after before existed status undone] :as c} {:keys [kind fingerprint real backup]} again]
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
                                            " directory, so " again " cannot restore it.")))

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

(defn written-text [id to existed fp]
  (str (if existed "Replaced " "Wrote a new ") to " (" (:size fp) " bytes). This is write " id
       "; the operator can undo it with relay undo " id ". The old version is kept."))

(defn call-lines
  "relay edits: each write, newest last."
  [calls zone]
  (if (empty? calls)
    ["No files have been written."]
    (for [{:keys [id actor at target existed status undone why]} calls
          :let [stamp (.format (java.time.format.DateTimeFormatter/ofPattern "yyyy-MM-dd HH:mm")
                               (.atZone ^java.time.Instant at zone))]]
      (str "Write " id ", " stamp ", by " actor ": "
           (case status
             :writing "relay stopped before it recorded what it did; check by hand"
             :failed (str "failed: " why)
             :written (str (if existed "replaced " "made ") target (when undone ", undone")))
           (when (= :writing status) (str " (" target ")"))
           "."))))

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

(defn world-now
  "What undo-problem needs, from the disk now. `backup` is the path of the
  kept original."
  [{:keys [target]} backup]
  (let [probe (probe-target target)
        b (when (and backup (fs/exists? backup)) (try (Files/readAllBytes (fs/path backup)) (catch java.io.IOException _ nil)))]
    {:kind (:kind probe)
     :real (:real probe)
     :fingerprint (when (= "file" (:kind probe)) (some-> (read-file-bytes target) fingerprint-bytes))
     :backup (some-> b fingerprint-bytes)}))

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

(defn set-xattrs!
  "Puts `attrs` ({name base64}) on the file at `p`. An attribute the system
  refuses to set (it keeps a few for itself) is left out."
  [p attrs]
  (when (seq attrs)
    (when-let [v (try (xattr-view p) (catch Exception _ nil))]
      (doseq [[n b64] attrs]
        (try (.write v n (ByteBuffer/wrap (.decode (Base64/getDecoder) ^String b64)))
             (catch Exception _ nil))))))

(defn keep-backup!
  "Keeps `bytes` at `backup`, with the file's extended attributes `attrs`
  beside it, and the bytes written beside it at `written`, so a write can
  be undone and its undo can be redone."
  [backup bytes written new-bytes & [attrs]]
  (fs/create-dirs (fs/parent backup))
  (when bytes (write-bytes-durably! backup bytes nil))
  (when (and bytes (seq attrs))
    (write-bytes-durably! (str backup ".xattrs") (.getBytes (pr-str (into {} attrs)) "UTF-8") nil))
  (write-bytes-durably! written new-bytes nil)
  (force-dir! (fs/parent backup)))

(defn read-kept-xattrs
  "The extended attributes kept beside the original at `backup`."
  [backup]
  (let [p (str backup ".xattrs")]
    (if (fs/exists? p)
      (try (let [m (clojure.edn/read-string (String. (Files/readAllBytes (fs/path p)) "UTF-8"))]
             (if (map? m) m {}))
           (catch Exception _ {}))
      {})))

(defn replace-file!
  "Puts `bytes` at `real`, a plain file, by renaming a temporary file over
  it, so a stop leaves the old file or the new one. The new file keeps the
  old one's permissions and extended attributes, or `attrs` when given
  (undo puts back the ones it kept)."
  [real ^bytes bytes id & [attrs]]
  (let [tmp (temp-name real id)
        perms (permissions real)
        attrs (or attrs (read-xattrs real))]
    (try (write-bytes-durably! tmp bytes perms)
         (set-xattrs! tmp attrs)
         (Files/move (fs/path tmp) (fs/path real) (into-array CopyOption [StandardCopyOption/ATOMIC_MOVE]))
         (force-dir! (parent-of real))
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
