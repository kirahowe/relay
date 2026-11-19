(ns relay.shell
  "The steward's shell: a Linux container with no network, a read-only
  root, the operator's chosen files mounted read-only at their own paths,
  and a scratch directory in memory. A role granted :shell runs commands
  in it with the `sh` tool, and reads what they print. The model's own
  code runs there and nowhere else; the harness stays on the host (plan
  O3).

  Houses. The roles with :shell and no :edit share one container, REPL
  and scratch directory, the shared house. A role granted :edit (relay.edit)
  has a house of its own: its own container, REPL, scratch directory and
  state, and mounts only its :edit folders and the folders marked trusted
  (house-of, houses, house-mounts, all pure). What another role reads or
  runs therefore never reaches the scratch directory a write is taken
  from, so decision 14 holds by construction: a role that edits your files
  never reads outside text, and nothing runs beside it that does. Every
  house of a data directory runs the one image.

  The walls are structural. relay composes every argument the runner gets
  (run-argv): `--network none` is always there, every mount ends in `:ro`,
  and relay.edn can name only the runner program, the files, the image
  and limits. It cannot add an option, a port or a writable mount.

  relay.edn's :house section:

    {:runner [\"container\"]      ; the program, default Apple container;
                                  ; [\"docker\"] or [\"podman\"] on Linux
     :mounts [\"/Users/you/Downloads\" ; read-only, at the same path inside
              {:path \"/Users/you/notes\" :trusted true}]
     :image \"...\"                ; default derived from the data directory
     :timeout-seconds 60          ; per command, enforced inside the VM
     :output-limit 32768          ; bytes kept of each of stdout and stderr
     :cpus 2 :memory \"2G\"}       ; given to the runner when set

  Names come from the data directory and the house (names), so two data
  directories, or two tests, never share a container or an image.

  Provenance: what a command prints shows the operator's files, so it is
  private. A mounted folder may also hold what someone else wrote (a
  download, a cloned repository, a saved mail), so a mount is outside
  text unless the operator marks it {:trusted true}. relay cannot tell
  which files a command read, so while any mount is not trusted, every
  result is contaminated and names each such folder as its source
  (files:<folder>), as a mail names its sender. With only trusted mounts
  a result is the operator's own.

  The scratch directory outlives a session, so whatever a session could
  have left there carries over: relay keeps the union of the labels
  of every session that ran a command since the container started, and
  of the untrusted folders mounted when it ran, and every result carries
  it. A session that read a stranger's mail and wrote to /scratch cannot
  pass that text to a later session as clean, nor can a folder marked
  trusted later clean what was copied from it. Which folders are trusted
  is part of the container's spec, so changing it starts a new container
  with an empty scratch. The labels are kept per house."
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [relay.durable :as durable])
  (:import (java.io ByteArrayOutputStream InputStream)
           (java.nio.channels FileChannel)
           (java.nio.charset StandardCharsets)
           (java.nio.file OpenOption StandardOpenOption)
           (java.security MessageDigest)))

;; --- settings

(def defaults
  {:runner ["container"]
   :mounts []
   :timeout-seconds 60
   :output-limit 32768})

(def max-timeout-seconds 3600)
(def max-output-limit 1000000)

(def scratch "/scratch")
(def user "steward")

(def setting-keys #{:runner :mounts :image :timeout-seconds :output-limit :cpus :memory})

(def image-pattern #"[a-z0-9][a-z0-9._/-]{0,127}(:[A-Za-z0-9_][A-Za-z0-9._-]{0,127})?")

(defn- argv? [x]
  (and (vector? x) (seq x)
       (every? #(and (string? %) (not (str/blank? %)) (not (re-find #"[\u0000\n\r]" %))) x)))

(defn path-problem
  "Why `p` cannot be a mount as written, or nil: it must be an absolute,
  normal path, other than /, that the runner's -v syntax can carry."
  [p]
  (cond
    (not (and (string? p) (not (str/blank? p)))) "it is not a path"
    (not (str/starts-with? p "/")) "it is not absolute"
    (= "/" p) "it is the whole disk"
    (re-find #"[:,\u0000-\u001f\u007f]" p) "it has a colon, a comma or a control character"
    (or (str/ends-with? p "/") (str/includes? p "//")) "it is not written plainly (a trailing or double slash)"
    (some #{"." ".."} (str/split p #"/")) "it has . or .. in it"
    (= p scratch) "it is the shell's own scratch directory"
    (some #(or (= p %) (str/starts-with? p (str % "/"))) ["/proc" "/sys" "/dev" "/tmp" "/scratch" "/etc" "/bin" "/sbin" "/usr" "/lib"])
    "it would cover part of the shell's own system"))

(def mount-keys #{:path :trusted})

(defn mount-path
  "The path of one :mounts entry: the entry itself, or its :path."
  [m]
  (if (map? m) (:path m) m))

(defn mount-trusted?
  "Whether a :mounts entry is marked as holding only what the operator
  wrote. A plain path is not."
  [m]
  (and (map? m) (true? (:trusted m))))

(defn mount-paths
  "The paths of :house's mounts, in order."
  [house]
  (mapv mount-path (:mounts house)))

(defn- mount-entry-problem
  "Why one :mounts entry cannot be used as written, or nil."
  [m]
  (cond
    (map? m) (cond
               (or (not (contains? m :path)) (seq (remove mount-keys (keys m))))
               "a mount is a path, or {:path \"/Users/you/notes\" :trusted true}"
               (not (boolean? (get m :trusted false))) ":trusted is true or false"
               :else (path-problem (:path m)))
    :else (path-problem m)))

(defn settings-problem
  "What is wrong with relay.edn's :house, as a sentence, or nil."
  [house]
  (let [where "relay.edn's :house"
        {:keys [runner mounts image timeout-seconds output-limit cpus memory]} (when (map? house) house)]
    (cond
      (not (map? house))
      (str where " is a map, such as {:mounts [\"/Users/you/notes\"]}, not " (pr-str house) ".")
      (seq (remove setting-keys (keys house)))
      (str where " takes " (str/join ", " (map str (sort setting-keys))) ", and nothing else; not "
           (str/join ", " (map pr-str (sort-by str (remove setting-keys (keys house))))) ".")
      (and (contains? house :runner) (not (argv? runner)))
      (str where " has :runner " (pr-str runner) "; it is the container program, such as [\"container\"] or [\"docker\"].")
      ;; relay always gives --network none itself; a runner that names a
      ;; network could only be a mistake.
      (some #(re-find #"(?i)net" %) runner)
      (str where " has :runner " (pr-str runner) ", which names a network. relay runs the shell with no"
           " network and composes its options itself; :runner is only the program.")
      (and (contains? house :mounts) (not (vector? mounts)))
      (str where " has :mounts " (pr-str mounts) "; it is a vector of absolute paths, each a string"
           " or {:path \"/Users/you/notes\" :trusted true}.")
      (some mount-entry-problem mounts)
      (let [m (first (filter mount-entry-problem mounts))]
        (str where " cannot mount " (pr-str m) ": " (mount-entry-problem m) "."))
      (and (seq mounts) (not (apply distinct? (map mount-path mounts))))
      (str where " names a path twice in :mounts.")
      (and (contains? house :image) (not (and (string? image) (re-matches image-pattern image))))
      (str where " has :image " (pr-str image) ", which is not an image name such as \"relay-shell:latest\".")
      (and (contains? house :timeout-seconds)
           (not (and (pos-int? timeout-seconds) (<= timeout-seconds max-timeout-seconds))))
      (str where " has :timeout-seconds " (pr-str timeout-seconds) "; it is a whole number from 1 to "
           max-timeout-seconds ".")
      (and (contains? house :output-limit)
           (not (and (pos-int? output-limit) (<= output-limit max-output-limit))))
      (str where " has :output-limit " (pr-str output-limit) "; it is a number of bytes from 1 to "
           max-output-limit ".")
      (and (contains? house :cpus) (not (and (pos-int? cpus) (<= cpus 64))))
      (str where " has :cpus " (pr-str cpus) "; it is a whole number from 1 to 64.")
      (and (contains? house :memory) (not (and (string? memory) (re-matches #"[1-9][0-9]{0,5}[KMG]" memory))))
      (str where " has :memory " (pr-str memory) "; it is an amount such as \"2G\" or \"512M\"."))))

(defn settings
  "relay.edn's :house with relay's defaults filled in, or nil when there
  is none."
  [config]
  (when-let [h (:house config)] (merge defaults h)))

;; --- what may not be mounted

(def ^:private home-secrets
  "Paths under the home directory that are never mounted, nor any path
  that holds one: where a user keeps keys, passwords, tokens and browser
  profiles, coding agents' settings and sessions, and relay's own
  settings. The same list agentloop's workbench refused to read. A name
  ending in * covers every name starting with it."
  ["Library/Keychains" ".ssh" ".gnupg" ".aws" ".netrc" ".git-credentials" ".docker" ".kube"
   ".npmrc" ".pypirc" ".password-store" ".config/gh" ".config/op" ".config/gcloud" ".azure"
   ".gem/credentials" ".cargo/credentials" ".cargo/credentials.toml" ".m2/settings.xml"
   ".terraform.d" ".kaggle" ".huggingface" ".cache/huggingface" ".codex*" ".claude*"
   "Library/Cookies" "Library/Safari" "Library/Containers/com.apple.Safari"
   "Library/Application Support/Google/Chrome" "Library/Application Support/Chromium"
   "Library/Application Support/BraveSoftware" "Library/Application Support/Microsoft Edge"
   "Library/Application Support/Arc" "Library/Application Support/Vivaldi"
   "Library/Application Support/com.operasoftware.Opera" "Library/Application Support/Firefox"
   "Library/Application Support/1Password" "Library/Application Support/Bitwarden"
   "Library/Group Containers/2BUA8C4S2C.com.1password"
   ".config/relay" ".relay" "Library/Application Support/relay"])

(defn forbidden
  "Every path no mount may be, hold or sit inside, for a home directory
  and a data directory: the secrets above, the data directory, and
  /Volumes/.timemachine. A path ending in * stands for every path that
  starts with what comes before it."
  [home data-dir]
  (concat (map #(str home "/" %) home-secrets)
          [data-dir "/Volumes/.timemachine"]))

(defn- under?
  "Whether path a is b or inside it."
  [a b]
  (or (= a b) (str/starts-with? a (str b "/"))))

(defn- parent-of [p]
  (let [i (str/last-index-of p "/")] (if (pos? i) (subs p 0 i) "/")))

(defn- covers?
  "Whether mounting `mount` would show any of `f`, or put the mount inside it."
  [mount f]
  (if (str/ends-with? f "*")
    (let [prefix (subs f 0 (dec (count f)))]
      (or (str/starts-with? mount prefix)
          (= "/" mount)
          (under? (parent-of prefix) mount)))
    (or (under? mount f) (under? f mount))))

(def ^:private firmlink-root
  "Where macOS keeps the data volume. Every firmlinked path, such as /Users
  or /private, is the same file under it, and a real path keeps whichever
  form it was given."
  "/System/Volumes/Data")

(defn unfirm
  "`p` as the path it is the same file as, without the data volume prefix."
  [p]
  (cond (= p firmlink-root) "/"
        (and p (str/starts-with? p (str firmlink-root "/"))) (subs p (count firmlink-root))
        :else p))

(defn- forbidden-why [f data-dir]
  (if (= f data-dir)
    "it is, holds or sits in relay's own data directory"
    (str "it is, holds or sits in " f ", which holds secrets")))

(def ^:private home-why "it is or holds your whole home directory")

(defn place-problem
  "Why relay may not open the absolute, plainly written path `p` to a role,
  or nil: it is, holds or sits inside the data directory, the home
  directory itself, or one of the secrets. A path under
  /System/Volumes/Data is checked as the path it is the same file as.
  /System and /System/Volumes hold the data volume. The shell's mounts and
  the folders a role may organize (relay.files) both pass through it."
  [p {:keys [home data-dir]}]
  (let [home (unfirm home) data-dir (unfirm data-dir)]
    (or (when (and (not= p firmlink-root) (under? firmlink-root p))
          "it holds the whole disk")
        (let [m (unfirm p)]
          (or (when (= "/" m) "it is the whole disk")
              (when (and home (under? home m)) home-why)
              (when-let [f (first (filter #(covers? m %) (forbidden home data-dir)))]
                (forbidden-why f data-dir)))))))

(defn mount-problem
  "Why `mount` may not be mounted, or nil: path-problem, then
  place-problem. Mounting /System or /System/Volumes can also wedge the
  container so it can be neither stopped nor removed."
  [mount where]
  (or (path-problem mount) (place-problem mount where)))

(defn ancestors-or-self [p]
  (take-while some? (iterate #(when-not (= "/" %) (parent-of %)) p)))

(defn same-file? [a b]
  (try (java.nio.file.Files/isSameFile (fs/path a) (fs/path b))
       (catch java.io.IOException _ false)))

(defn same-place-overlap?
  "Whether existing paths `a` and `b` are, hold or sit in the same place
  on the disk, whatever they are spelled as: through links, and in other
  letter case on a case-insensitive disk. False when either does not
  exist. Edge: it reads the disk."
  [a b]
  (boolean
   (and (fs/exists? a) (fs/exists? b)
        (let [inside? (fn [x y] (some #(same-file? % y) (ancestors-or-self x)))
              ra (str (fs/real-path a))
              rb (str (fs/real-path b))]
          (or (inside? ra rb) (inside? rb ra))))))

(defn identity-problem
  "Why the existing path `mount` may not be mounted, comparing files rather
  than spellings, or nil: it is, holds or sits in one of the forbidden
  places that exist (the wildcard ones aside, which mount-problem covers),
  or it is or holds the home directory. Catches what a path check cannot
  see, such as another name for the same directory."
  [mount {:keys [home data-dir]}]
  (let [mine (ancestors-or-self mount)
        inside? (fn [f] (some #(same-file? % f) mine))
        holds? (fn [f] (some #(same-file? mount %) (ancestors-or-self f)))]
    (or (when (and home (fs/exists? home) (holds? home)) home-why)
        (first (for [f (forbidden home data-dir)
                     :when (and (not (str/ends-with? f "*")) (fs/exists? f)
                                (or (inside? f) (holds? f)))]
                 (forbidden-why f data-dir))))))

(defn mounts-problem
  "The first mount in :house that may not be mounted, as a sentence, or nil."
  [house where]
  (first (for [m (mount-paths house)
               :let [why (mount-problem m where)]
               :when why]
           (str "relay.edn's :house cannot mount " m ": " why "."))))

;; --- houses: which roles share a container, all pure

(def shared
  "The key of the house that every role with :shell and no :edit shares:
  one container, one REPL, one scratch directory."
  "shared")

(defn- grant-of [config role]
  (let [g (get-in config [:grants role])] (when (map? g) g)))

(defn shell-roles
  "The roles granted :shell, sorted."
  [config]
  (vec (sort (for [[r g] (when (map? (:grants config)) (:grants config))
                   :when (and (string? r) (map? g) (true? (:shell g)))]
               r))))

(defn edit-role?
  "Whether a role is granted :edit (relay.edit)."
  [config role]
  (boolean (some-> (grant-of config role) (contains? :edit))))

(defn house-of
  "The key of the house a role works in, a function of the settings and
  the role alone: a role granted :edit has a house of its own, so what
  runs beside it can never write to its scratch directory, read its
  folders or share its REPL; every other role with the shell shares one.
  Decision 14: a role that edits your files never reads outside text,
  and that holds only while nothing else runs where it works."
  [config role]
  (if (edit-role? config role) (str "edit:" role) shared))

(defn house-role
  "The role whose own house `key` is, or nil for the shared house."
  [key]
  (when (str/starts-with? key "edit:") (subs key 5)))

(defn houses
  "Every house the settings call for, as {key [roles]} sorted by key: the
  shared house when some role without :edit has the shell, and one house
  for each role with :edit and :shell. Pure."
  [config]
  (into (sorted-map)
        (map (fn [[k rs]] [k (vec rs)]))
        (group-by #(house-of config %) (shell-roles config))))

(defn house-label
  "How the operator is told which house, given the keys of every house in
  use: by the role whose own it is, \"the shared shell\", or just \"the
  shell\" when there is only the one."
  [key all-keys]
  (cond (house-role key) (str "the shell of " (house-role key))
        (= 1 (count all-keys)) "the shell"
        :else "the shared shell"))

(defn edit-folders
  "The folders a role may edit, as written."
  [config role]
  (let [f (:edit (grant-of config role))]
    (if (sequential? f) (vec (filter string? f)) [])))

(defn house-mounts
  "The :mounts a house is run with. The shared house has relay.edn's
  :house :mounts as written. A house of an :edit role has only its own
  :edit folders and the mounts marked :trusted, all trusted: a folder
  that may hold what a stranger wrote is never mounted where a role that
  edits your files works. An :edit folder already inside a trusted mount
  is not mounted twice. Pure."
  [config key]
  (let [ms (let [m (:mounts (when (map? (:house config)) (:house config)))] (if (sequential? m) (vec m) []))]
    (if-let [role (house-role key)]
      (let [trusted (filterv mount-trusted? ms)
            held (map mount-path trusted)]
        (into trusted
              (for [f (edit-folders config role)
                    :when (not-any? #(under? f %) held)]
                {:path f :trusted true})))
      ms)))

(defn house-settings
  "relay.edn's :house with the defaults filled in and the :mounts of one
  house (house-mounts), or nil when there is no :house."
  [config key]
  (when (:house config)
    (assoc (merge defaults (:house config)) :mounts (house-mounts config key))))

(defn place-mounts
  "Every folder any house mounts, as :mounts entries, for the checks on
  moving files: :house's mounts, and each :edit folder as a trusted one.
  A path that is trusted anywhere counts as trusted. Pure."
  [config]
  (let [all (concat (house-mounts config shared)
                    (mapcat #(house-mounts config %) (filter house-role (keys (houses config)))))]
    (let [by-path (group-by mount-path all)]
      (vec (for [p (distinct (map mount-path all))
                 :let [ms (get by-path p)]]
             (or (first (filter mount-trusted? ms)) (first ms)))))))

;; --- names and argument vectors, all pure

(defn- sha256-hex [^String s]
  (let [d (.digest (MessageDigest/getInstance "SHA-256") (.getBytes s StandardCharsets/UTF_8))]
    (apply str (map #(format "%02x" (bit-and % 0xff)) d))))

(defn names
  "The container's and the image's names for a data directory, given as
  its real absolute path, and for one house of it (`key`, shared when
  omitted). Derived from the data directory, so data directories never
  share. Every house of a data directory runs the one image, which holds
  no data; a house other than the shared one has a container, a state
  directory (:house-dir) and a label of its own, derived from its key."
  ([house real-data-dir] (names house real-data-dir shared))
  ([house real-data-dir key]
   (let [h (subs (sha256-hex real-data-dir) 0 12)
         own? (not= key shared)
         id (if own? (str h "-" (subs (sha256-hex key) 0 8)) h)]
     {:id id
      :house-dir (if own? (str "edit-" (subs id (inc (count h)))) "shared")
      :container (str "relay-shell-" id)
      :image (or (:image house) (str "relay-shell-" h ":latest"))})))

(def start-command
  "What the container runs as its main process: the image's own script,
  which keeps the REPL running (resources/house/relay-house-start) and
  sleeps."
  "relay-house-start")

(def mcp-command
  "The image's script that starts ClojureMCP's REPL tool on stdio, which
  connects to the REPL start-command keeps (resources/house/relay-house-mcp)."
  "relay-house-mcp")

(def repl-port "Where the REPL listens, on the container's own loopback." 7888)

(defn run-argv
  "The command that starts the container. Every option is relay's:
  no network, a read-only root, scratch and /tmp in memory, and each
  mount read-only at its own path. `mounts` are [source target] pairs,
  source being the real path of target."
  [house {:keys [container image id]} mounts]
  (let [{:keys [runner cpus memory]} (merge defaults house)]
    (-> (vec runner)
        (into ["run" "--detach" "--name" container "--init"
               "--network" "none" "--read-only"
               "--tmpfs" scratch "--tmpfs" "/tmp"
               "--label" (str "relay.shell=" id)])
        (into (when cpus ["--cpus" (str cpus)]))
        (into (when memory ["--memory" memory]))
        (into (mapcat (fn [[source target]] ["--volume" (str source ":" target ":ro")]) mounts))
        (into [image start-command]))))

(defn exec-argv
  "The command that runs `command` with sh in the container, as the
  unprivileged user, in the scratch directory, for at most `seconds`: the
  limit is enforced by timeout inside the VM, since ending the runner's
  client on the host does not end what it started there."
  [house {:keys [container]} seconds command]
  (into (vec (:runner (merge defaults house)))
        ["exec" "--interactive" "--user" user "--workdir" scratch container
         "timeout" "-k" "5" (str seconds) "sh" "-c" command]))

(defn mcp-argv
  "The command that starts the REPL's MCP server inside the container, on
  stdio, as the unprivileged user, for at most `seconds`. Every word but
  the runner's program is relay's: no model text reaches it."
  [house {:keys [container]} seconds]
  (into (vec (:runner (merge defaults house)))
        ["exec" "--interactive" "--user" user "--workdir" scratch container
         "timeout" "-k" "5" (str seconds) mcp-command]))

(def read-script
  "What reads one file of scratch for relay.edit: the path is $1, taken
  as its real path, and it must be a plain file under /scratch."
  (str "p=$(readlink -f -- \"$1\") || exit 4; "
       "case \"$p\" in /scratch/*) ;; *) echo \"not in /scratch\" >&2; exit 3;; esac; "
       "[ -f \"$p\" ] && [ ! -L \"$p\" ] || { echo \"not a file\" >&2; exit 4; }; "
       "exec cat -- \"$p\""))

(defn read-argv
  "The command that prints the bytes of the file at `path` in scratch."
  [house {:keys [container]} path]
  (into (vec (:runner (merge defaults house)))
        ["exec" "--user" user "--workdir" scratch container "sh" "-c" read-script "sh" path]))

(defn probe-argv [house {:keys [container]}]
  (into (vec (:runner (merge defaults house))) ["exec" container "true"]))

(defn remove-argv [house {:keys [container]}]
  (into (vec (:runner (merge defaults house))) ["rm" "--force" container]))

(defn image-remove-argv [house {:keys [image]}]
  (into (vec (:runner (merge defaults house))) ["image" "rm" image]))

(defn image-inspect-argv [house {:keys [image]}]
  (into (vec (:runner (merge defaults house))) ["image" "inspect" image]))

(defn build-argv [house {:keys [image]} containerfile context]
  (into (vec (:runner (merge defaults house))) ["build" "--tag" image "--file" containerfile context]))

(defn spec
  "A digest of how the container is run and which of its `mounts` are
  trusted, so a change to either restarts it. A folder trusted only now
  could have put a stranger's text in scratch before; a new container
  starts with an empty one."
  [run-argv mounts]
  (sha256-hex (pr-str [run-argv (mapv (juxt mount-path mount-trusted?) mounts)])))

;; --- what the steward reads back

(defn result-text
  "What the steward is told of one command: its output, what it said on
  stderr, and how it ended, each part only when there is something to say."
  [{:keys [exit out err out-cut err-cut timed-out]} {:keys [timeout-seconds output-limit]}]
  (let [cut (fn [s cut?] (cond-> s cut? (str "\n[cut: more than " output-limit " bytes]")))
        parts (cond-> []
                (seq out) (conj (cut out out-cut))
                (seq err) (conj (str "stderr:\n" (cut err err-cut)))
                timed-out (conj (str "The command ran out of time after " timeout-seconds " seconds and was stopped."))
                (and (not timed-out) (not (zero? exit))) (conj (str "Exit status " exit "."))
                (and (empty? out) (empty? err) (not timed-out) (zero? exit)) (conj "(no output)"))]
    ;; A part that already ends its line needs no newline after it.
    (reduce (fn [acc part] (if (or (empty? acc) (str/ends-with? acc "\n")) (str acc part) (str acc "\n" part)))
            "" parts)))

(def ^:private label-limit
  "The most characters of a folder's name its source keeps."
  90)

(defn mount-label
  "The source label naming a mounted folder: files:<its last name>, lower
  case, with anything outside the label charset as a hyphen."
  [path]
  (let [n (-> (str/lower-case (or (last (str/split (str path) #"/")) ""))
              (str/replace #"[^a-z0-9_.@+\-]+" "-")
              (str/replace #"^[-.]+|-+$" ""))
        n (subs n 0 (min (count n) label-limit))]
    (str "files:" (if (str/blank? n) "folder" n))))

(defn mount-sources
  "The sources every result carries: each mounted folder not marked
  trusted, since relay cannot tell what a command read."
  [house]
  (vec (sort (distinct (map (comp mount-label mount-path) (remove mount-trusted? (:mounts house)))))))

(defn provenance
  "{:labels :sources} of what a command printed. Labels: private, since it
  shows the operator's files; contaminated and each untrusted folder when
  any is mounted; and whatever any session that used the shell since the
  container started could have left in scratch. Sources, what the
  operator is told it drew on: the untrusted folders. Scratch is no
  source of its own: what is there came through sessions, which carry
  their own."
  [house scratch-labels]
  (let [srcs (mount-sources house)]
    {:labels (vec (sort (distinct (concat ["private"] (when (seq srcs) (cons "contaminated" srcs)) scratch-labels))))
     :sources srcs}))

;; --- the edges: running the runner

(defn- read-bounded
  "Reads all of `in`, keeping at most `limit` bytes. Returns [text cut?]."
  [^InputStream in limit]
  (let [kept (ByteArrayOutputStream.)
        buf (byte-array 8192)]
    (loop [total 0]
      (let [n (.read in buf)]
        (if (neg? n)
          [(String. (.toByteArray kept) StandardCharsets/UTF_8) (> total limit)]
          (do (when (< (.size kept) limit)
                (.write kept buf 0 (int (min n (- limit (.size kept))))))
              (recur (+ total n))))))))

(defn- program [argv]
  (let [prog (first argv)]
    (or (if (str/includes? prog "/")
          (when (fs/executable? prog) (str prog))
          (some-> (fs/which prog {:paths ["/opt/homebrew/bin" "/usr/local/bin" "/usr/bin" "/bin"
                                           "/usr/sbin" "/sbin"]})
                  str))
        (throw (ex-info (str "relay cannot find " prog ", the program that runs the shell (:house :runner).")
                        {:relay/usage true})))))

(defn run-runner!
  "Runs `argv` with empty stdin and a minimal environment, for at most `ms`.
  Returns {:exit :out :err :out-cut :err-cut :timed-out :ms}, keeping at
  most `limit` bytes of each stream."
  [argv {:keys [ms limit] :or {ms 120000 limit 1000000}}]
  (let [t0 (System/currentTimeMillis)
        proc (p/process (into [(program argv)] (rest argv))
                        {:in "" :out :stream :err :stream
                         :env {"PATH" "/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin"
                               "HOME" (System/getProperty "user.home")}})
        out (future (read-bounded (:out proc) limit))
        err (future (read-bounded (:err proc) limit))
        exited (deref proc ms ::timeout)]
    (if (= ::timeout exited)
      (do (p/destroy-tree proc)
          {:exit -1 :out "" :err "" :timed-out true :ms (- (System/currentTimeMillis) t0)})
      (let [[o oc] (deref out 5000 ["" false])
            [e ec] (deref err 5000 ["" false])]
        {:exit (:exit exited) :out o :err e :out-cut oc :err-cut ec :timed-out false
         :ms (- (System/currentTimeMillis) t0)}))))

;; --- the state relay keeps beside each container

(defn- state-dir [ctx] (fs/path (:data-dir ctx) "shell" (get-in ctx [:names :house-dir])))
(defn- state-file [ctx] (fs/path (state-dir ctx) "container.edn"))

(def ^:private jvm-lock (Object.))

(defn- with-lock
  "Runs f with the house's shell lock held, so that two processes never
  start, stop or relabel its container at once."
  [ctx f]
  (locking jvm-lock
    (let [file (fs/path (state-dir ctx) ".lock")]
      (fs/create-dirs (fs/parent file))
      (with-open [ch (FileChannel/open file (into-array OpenOption [StandardOpenOption/CREATE
                                                                    StandardOpenOption/WRITE]))
                  _lock (.lock ch)]
        (f)))))

(defn- read-state [ctx]
  (let [f (state-file ctx)]
    (when (fs/exists? f)
      (try (let [s (edn/read-string (slurp (str f)))] (when (map? s) s))
           (catch Exception _ nil)))))

(defn- write-state! [ctx s]
  (durable/write! (str (state-file ctx)) (pr-str s) false))

;; --- the container's life

(defn- real-data-dir [data-dir] (str (fs/real-path data-dir)))

(defn context
  "What the edges need for one house of a data directory and config (the
  shared one when `key` is left out; house-of says which a role works
  in): the settings with the house's own mounts, the names, the run argv
  and its spec. Throws when a mount cannot be used: each must exist, and
  its real path must pass mount-problem and identity-problem too, so
  neither a symbolic link nor another name for the same directory can
  point a mount at a secret."
  ([data-dir config] (context data-dir config shared))
  ([data-dir config key]
   (let [house (or (house-settings config key)
                   (throw (ex-info "relay.edn has no :house section, so there is no shell." {:relay/usage true})))
         real-dir (real-data-dir data-dir)
         home (str (fs/real-path (System/getProperty "user.home")))
         names (names house real-dir key)
         own (set (edit-folders config (house-role key)))
         mounts (vec (for [m (mount-paths house)]
                       (let [real (when (fs/exists? m) (str (fs/real-path m)))
                             where (if (own m)
                                     (str "role " (house-role key) "'s :edit folder " m)
                                     (str "relay.edn's :house mounts " m))]
                         (when-not real
                           (throw (ex-info (str where ", which does not exist.") {:relay/usage true})))
                         (when-let [why (or (mount-problem real {:home home :data-dir real-dir})
                                            (identity-problem real {:home home :data-dir real-dir}))]
                           (throw (ex-info (if (own m)
                                             (str where " cannot be mounted (" real "): " why ".")
                                             (str "relay.edn's :house cannot mount " m " (" real "): " why "."))
                                           {:relay/usage true})))
                         [real m])))
         _ (when (house-role key)
             ;; As the disk has them: a link or other letter case must not
             ;; put an untrusted mount into a house that edits your files.
             (when-let [[m u] (first (for [m (distinct (concat (map second mounts) (edit-folders config (house-role key))))
                                           um (house-mounts config shared)
                                           :let [u (mount-path um)]
                                           :when (and (not (mount-trusted? um)) (string? u) (fs/exists? m) (same-place-overlap? m u))]
                                       [m u]))]
               (throw (ex-info (str "The shell of " (house-role key) " mounts " m ", and the :house mount " u " is not marked :trusted,"
                                    " yet on the disk one is or holds the other. What is there may be outside text, so relay"
                                    " does not start this shell.")
                               {:relay/usage true}))))
         argv (run-argv house names mounts)]
     {:house house :key key :names names :run-argv argv :spec (spec argv (:mounts house)) :data-dir data-dir})))

(defn running?
  "Whether the container answers."
  [{:keys [house names]}]
  (zero? (:exit (run-runner! (probe-argv house names) {:ms 30000 :limit 4096}))))

(defn- runner-said [{:keys [out err]}]
  (let [s (str/trim (str err "\n" out))]
    (if (str/blank? s) "it said nothing" (last (str/split-lines s)))))

(defn image-present? [{:keys [house names]}]
  (zero? (:exit (run-runner! (image-inspect-argv house names) {:ms 30000 :limit 4096}))))

(defn image-check?
  "Whether relay status should look for the shell's image: relay.edn has
  :house and grants some role the shell. Pure."
  [config]
  (boolean (and (contains? config :house) (some #(true? (:shell %)) (vals (:grants config))))))

(defn image-notice
  "The one line relay status shows when the shell has no image, or nil.
  `present` is what looking found: true, false, or {:error text} when
  relay could not ask. Pure."
  [config present]
  (when (image-check? config)
    (cond
      (map? present) (str "relay could not look for the shell's image: " (:error present) ".")
      (not present) (str "The shell has no image, so "
                         (or (first (sort (for [[r g] (:grants config) :when (true? (:shell g))] r))) "the steward")
                         " cannot use it. Make it with:\n  relay house build"
                         "\nIf Apple's container system is not running, first:\n  container system start"))))

(defn up!
  "Makes sure the container runs with the current settings. Returns
  :running when it already did, :started when relay started it. A
  container started with other settings is replaced; a new container has
  an empty scratch directory, and so no scratch labels."
  [{:keys [spec house names run-argv] :as ctx}]
  (with-lock ctx
    (fn []
      (let [st (read-state ctx)]
        (if (and (= spec (:spec st)) (running? ctx))
          :running
          (do
            (when-not (image-present? ctx)
              (throw (ex-info (str "The shell's image " (:image names) " is not built. Run relay house build.")
                              {:relay/usage true})))
            (run-runner! (remove-argv house names) {:ms 60000 :limit 4096})
            (let [r (run-runner! run-argv {:ms 120000 :limit 65536})]
              (when-not (zero? (:exit r))
                (throw (ex-info (str "The shell would not start: " (runner-said r)) {:relay/usage true}))))
            (write-state! ctx {:spec spec :scratch-labels [] :container (:container names)
                                 :runner (vec (:runner (merge defaults house)))})
            :started))))))

(defn down!
  "Removes the container, and its scratch directory with it. Returns
  :stopped, or :absent when nothing was running."
  [{:keys [house names] :as ctx}]
  (with-lock ctx
    (fn []
      (let [was (running? ctx)]
        (run-runner! (remove-argv house names) {:ms 60000 :limit 4096})
        (fs/delete-if-exists (state-file ctx))
        (if was :stopped :absent)))))

(defn remove-image!
  "Removes the data directory's image when relay named it; an image
  :house names is the operator's, perhaps shared, and is kept. Returns
  :removed, :kept or :absent."
  [{:keys [house names] :as ctx}]
  (cond
    (:image house) :kept
    (not (image-present? ctx)) :absent
    :else (let [r (run-runner! (image-remove-argv house names) {:ms 120000 :limit 4096})]
            (when-not (zero? (:exit r))
              (throw (ex-info (str "The shell's image " (:image names) " could not be removed: "
                                   (runner-said r))
                              {:relay/usage true})))
            :removed)))

(defn remove!
  "Removes the container and, when relay named it, its image, so a data
  directory leaves nothing behind. Returns {:container
  :stopped|:absent :image :removed|:kept|:absent}. With several houses,
  which share the image, use remove-all!."
  [ctx]
  (let [container (down! ctx)]
    {:container container :image (remove-image! ctx)}))

(defn remove-all!
  "Removes every house's container, then the image they share. `ctxs` are
  the houses' contexts. Returns {:containers {house-key :stopped|:absent}
  :image :removed|:kept|:absent}."
  [ctxs]
  (let [containers (into (sorted-map) (for [c ctxs] [(:key c) (down! c)]))]
    {:containers containers :image (remove-image! (first ctxs))}))

(defn retire-stale!
  "Removes the containers of houses relay.edn no longer calls for (a role
  that lost :edit, or a data directory with no role left on the shared
  shell), found by the state each house keeps beside its container, and
  forgets that state. Returns the names of the containers it removed."
  [data-dir config]
  (let [real (real-data-dir data-dir)
        live (set (for [k (keys (houses config))] (:house-dir (names {} real k))))
        root (fs/path data-dir "shell")]
    (vec (when (fs/directory? root)
           (for [d (fs/list-dir root)
                 :when (and (fs/directory? d) (not (live (str (fs/file-name d)))))
                 :let [f (fs/path d "container.edn")
                       st (when (fs/exists? f)
                            (try (let [x (edn/read-string (slurp (str f)))] (when (map? x) x))
                                 (catch Exception _ nil)))]
                 :when (and (string? (:container st)) (argv? (:runner st)))]
             (do (run-runner! (into (vec (:runner st)) ["rm" "--force" (:container st)]) {:ms 60000 :limit 4096})
                 (fs/delete-if-exists f)
                 (:container st)))))))

(defn status
  "{:running :current :image-present}: whether it answers, whether it runs
  with the current settings, and whether the image is built."
  [{:keys [spec] :as ctx}]
  (let [running (running? ctx)]
    {:running running
     :current (and running (= spec (:spec (read-state ctx))))
     :image-present (image-present? ctx)}))

(defn containerfile
  "The Containerfile relay builds the image from, as a file path."
  []
  (let [r (io/resource "house/Containerfile")]
    (when-not r (throw (ex-info "relay cannot find its Containerfile (resources/house)." {})))
    (str (fs/path (io/file r)))))

(defn build-image!
  "Builds the image, which needs the network. Every house of the data
  directory runs it."
  [{:keys [house names]}]
  (let [cf (containerfile)
        r (run-runner! (build-argv house names cf (str (fs/parent cf))) {:ms (* 30 60 1000) :limit 200000})]
    (when-not (zero? (:exit r))
      (throw (ex-info (str "The shell's image did not build: " (runner-said r)) {:relay/usage true})))))

(defn- restart-if-running! [ctx]
  (if (running? ctx)
    (do (down! ctx) (up! ctx) true)
    false))

(defn build!
  "Builds the image, then restarts the container if it was running, so it
  runs the new image. Returns {:restarted bool}."
  [ctx]
  (build-image! ctx)
  {:restarted (restart-if-running! ctx)})

(defn build-all!
  "Builds the image once, then restarts each of the houses `ctxs` that was
  running. Returns {:restarted [house-key ...]}."
  [ctxs]
  (build-image! (first ctxs))
  {:restarted (vec (for [c ctxs :when (restart-if-running! c)] (:key c)))})

(defn contexts
  "A context for each house relay.edn calls for, in key order, or [] when
  nothing has the shell."
  [data-dir config]
  (if (:house config)
    (vec (for [k (keys (houses config))] (context data-dir config k)))
    []))

(defn- record-session!
  "Notes that a session holding `session-labels` is about to run a command,
  which may write to scratch, and returns the scratch labels from before.
  Every writer records before its command runs, so a command that reads
  the scratch labels again when it ends (scratch-labels) sees every
  session that could have written to scratch while it ran."
  [ctx session-labels]
  (with-lock ctx
    (fn []
      (let [st (read-state ctx)
            before (vec (:scratch-labels st))
            now (vec (sort (distinct (concat before session-labels))))]
        (when (and st (not= now before))
          (write-state! ctx (assoc st :scratch-labels now)))
        before))))

(defn- scratch-labels
  "The scratch labels as they stand now, read under the lock."
  [ctx]
  (with-lock ctx #(vec (:scratch-labels (read-state ctx)))))

(defn run-in-shell!
  "Runs one thing in the container for a session holding `session-labels`,
  with the provenance an sh result has. Starts the container first when
  relay has not started it with the current settings. `run` is called with
  no arguments, once or twice, and returns what run-runner! does ({:exit
  :out :err :out-cut :err-cut :timed-out :ms}); it is called a second
  time when the first failed with the container gone. Returns {:content
  :labels :sources} (provenance); throws when the shell cannot be reached
  at all. sh! and relay.repl both run through it, so a result of either
  carries the same labels."
  [{:keys [house spec] :as ctx} session-labels run]
  (let [{:keys [timeout-seconds] :as h} (merge defaults house)
        _ (when-not (= spec (:spec (read-state ctx))) (up! ctx))
        ;; What the command could copy into scratch: the session's own
        ;; labels and the untrusted folders'. Recorded before it runs, so
        ;; scratch keeps it whatever relay.edn says of the folders later.
        writes (:labels (provenance house session-labels))
        attempt (fn []
                  (let [before (record-session! ctx writes)]
                    [before (run)]))
        [before r] (let [[_ r :as first-try] (attempt)]
                     ;; A failure with the container gone means the command
                     ;; never ran: start it and run the command once more.
                     (if (and (not (zero? (:exit r))) (not (:timed-out r)) (not (running? ctx)))
                       (do (up! ctx) (attempt))
                       first-try))
        ;; What scratch held when the command started, and whatever a
        ;; session running beside it could have written there before it
        ;; ended. A container replaced meanwhile empties the second part,
        ;; never the first.
        {:keys [labels sources]} (provenance house (concat before (scratch-labels ctx)))]
    (when (:timed-out r)
      (throw (ex-info "The shell did not answer." {:relay/labels labels})))
    {:content (result-text (assoc r :timed-out (and (contains? #{124 137} (:exit r))
                                                    (>= (:ms r) (* 1000 timeout-seconds))))
                           h)
     :labels labels
     :sources sources}))

(defn sh!
  "Runs `command` in the container for a session holding `session-labels`
  (run-in-shell!)."
  [{:keys [house names] :as ctx} session-labels command]
  (let [{:keys [timeout-seconds output-limit]} (merge defaults house)]
    (run-in-shell! ctx session-labels
          #(run-runner! (exec-argv house names timeout-seconds command)
                        {:ms (* 1000 (+ timeout-seconds 30)) :limit output-limit}))))

(defn scratch-labels-now
  "The labels the house's scratch directory holds now: the union of every
  session that ran something in its container since it started.
  relay.edits refuses to copy out of scratch while any of them names
  outside text. In a house of an :edit role only that role's own sessions
  can have written there."
  [ctx]
  (scratch-labels ctx))

(def max-file-bytes
  "The most bytes relay.edit takes from scratch in one file."
  50000000)

(defn read-scratch!
  "The bytes of the plain file at `path` under /scratch, read by relay
  itself with the runner: {:bytes ...}, or {:error why} when it is not
  such a file, is too big, or cannot be reached. Binary safe."
  [{:keys [house names]} path]
  (let [argv (read-argv house names path)
        proc (p/process (into [(program argv)] (rest argv))
                        {:in "" :out :stream :err :stream
                         :env {"PATH" "/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin"
                               "HOME" (System/getProperty "user.home")}})
        err (future (read-bounded (:err proc) 4096))
        kept (ByteArrayOutputStream.)
        buf (byte-array 65536)
        in ^InputStream (:out proc)
        cut? (loop []
               (let [n (.read in buf)]
                 (cond (neg? n) false
                       (> (+ (.size kept) n) max-file-bytes) true
                       :else (do (.write kept buf 0 n) (recur)))))]
    (if cut?
      (do (p/destroy-tree proc) {:error (str "it is more than " max-file-bytes " bytes")})
      (let [exit (:exit (deref proc 30000 {:exit -1}))
            [e _] (deref err 5000 ["" false])]
        (if (zero? exit)
          {:bytes (.toByteArray kept)}
          {:error (case exit
                    3 "it is not under /scratch"
                    4 "it is not a plain file"
                    (let [m (str/trim e)] (if (str/blank? m) "relay could not read it from the shell" m)))})))))

;; --- the tool

(defn tool-description [house]
  (let [{:keys [mounts timeout-seconds output-limit]} (merge defaults house)]
    (str "Run a shell command with sh -c on your own Linux machine. It has no network. "
         (if (seq mounts)
           (str "The operator's files are there read-only, at the same paths: " (str/join ", " (map mount-path mounts)) ". ")
           "None of the operator's files are mounted. ")
         "Write only under " scratch ", which is the working directory and is kept between"
         " commands until the machine restarts. It has coreutils, find, grep, rg, awk, sed, python3,"
         " sqlite3, jq, pdftotext, file, tar, zip and unzip. A role with clojure_eval also has a Clojure REPL"
         " with tablecloth, POI, docjure and odfdom. A command may run " timeout-seconds
         " seconds; output past " output-limit " bytes is cut.")))
