(ns relay.houses-test
  "One shell house per role that edits files (relay#385, decision 14).

  The roles with :shell and no :edit share a house. A role with :edit has
  a house of its own: its own container, REPL, scratch directory and
  mounts (the trusted mounts, which hold its :edit folders, never an
  untrusted one). The assignment is a pure function of the settings; the properties
  judge it with a model built from the generated features, never from the
  code under test. The stand-in runner keeps one scratch directory per
  container, so the tests see which house a command ran in, what it
  could reach, and what the write backstop reads."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [relay.cli :as cli]
            [relay.config :as config]
            [relay.core :as core]
            [relay.dispatch :as dispatch]
            [relay.edit :as edit]
            [relay.files :as files]
            [relay.inbound :as inbound]
            [relay.log :as log]
            [relay.shell :as shell]
            [relay.tools :as tools]))

;; --- the assignment, pure

(def folder-pool ["/f/a" "/f/b" "/f/c"])
(def trusted-pool ["/t/x" "/t/y" "/f/a" "/f"])
(def untrusted-pool ["/u/p" "/u/q" "/f/b/inbox"])

(def gen-role-spec
  (gen/hash-map :shell gen/boolean
                :edit (gen/one-of [(gen/return nil)
                                   (gen/fmap #(vec (distinct %)) (gen/vector (gen/elements folder-pool) 1 2))])))

(defn- within-any? [f paths] (some #(or (= f %) (str/starts-with? f (str % "/"))) paths))

(defn- trusting-edit-folders
  "The model with every :edit folder that no trusted mount holds added as
  a trusted mount of its own, as relay requires of a loaded relay.edn."
  [{:keys [roles trusted] :as spec}]
  (let [folders (distinct (mapcat :edit (vals roles)))]
    (assoc spec :trusted (vec (distinct (concat trusted (remove #(within-any? % trusted) folders)))))))

(def gen-spec
  "A model of relay.edn: roles with a shell or not, with :edit folders or
  not, and the house's mounts. Every :edit folder is a trusted mount or
  inside one, as relay requires."
  (gen/fmap trusting-edit-folders
            (gen/hash-map
             :roles (gen/fmap #(into (sorted-map) %)
                              (gen/map (gen/elements ["a" "b" "c" "d" "e" "shared"]) gen-role-spec {:max-elements 5}))
             :trusted (gen/fmap #(vec (distinct %)) (gen/vector (gen/elements trusted-pool) 0 3))
             :untrusted (gen/fmap #(vec (distinct %)) (gen/vector (gen/elements untrusted-pool) 0 3)))))

(defn- config-of
  "relay.edn's data for a model, grants in `order` (a shuffle of the roles)."
  [{:keys [roles trusted untrusted]} & [order]]
  {:house {:mounts (vec (concat (map #(hash-map :path % :trusted true) trusted) untrusted))}
   :grants (into (array-map)
                 (for [r (or order (keys roles)) :let [{:keys [shell edit]} (get roles r)]]
                   [r (cond-> {} shell (assoc :shell true) edit (assoc :edit edit))]))})

(defn- expected-houses
  "What the model says: roles with the shell and no :edit share; each with
  both has its own."
  [{:keys [roles]}]
  (let [shell (filter #(:shell (get roles %)) (keys roles))
        editing (filter #(:edit (get roles %)) shell)
        plain (remove #(:edit (get roles %)) shell)]
    (into (sorted-map)
          (concat (when (seq plain) [["shared" (vec (sort plain))]])
                  (for [r editing] [(str "edit:" r) [r]])))))

(defspec each-shell-role-is-in-exactly-the-house-its-grants-call-for 300
  (prop/for-all [spec gen-spec
                 order (gen/shuffle ["a" "b" "c" "d" "e" "shared"])]
    (let [roles (filter (set (keys (:roles spec))) order)
          c (config-of spec roles)]
      (and (= (expected-houses spec) (shell/houses c))
           (= (expected-houses spec) (shell/houses (config-of spec)))
           ;; a role's house is a function of its own grants alone
           (every? (fn [r] (= (if (and (:edit (get-in spec [:roles r]))) (str "edit:" r) "shared")
                              (shell/house-of c r)))
                   (keys (:roles spec)))
           ;; a house of an :edit role holds that role and nobody else
           (every? (fn [[k rs]] (or (= "shared" k) (= [(shell/house-role k)] rs))) (shell/houses c))))))

(defspec an-edit-house-mounts-only-its-folders-and-trusted-mounts 300
  (prop/for-all [spec gen-spec]
    (let [c (config-of spec)
          trusted (set (:trusted spec))
          untrusted (set (:untrusted spec))]
      (and (= (:mounts (:house c)) (shell/house-mounts c shell/shared))
           (every?
            (fn [[k [role]]]
              (or (= "shared" k)
                (let [ms (shell/house-mounts c k)
                      paths (map shell/mount-path ms)
                      folders (:edit (get-in spec [:roles role]))]
                  (and (every? shell/mount-trusted? ms)
                       (apply distinct? (or (seq paths) [::none]))
                       ;; nothing outside what the operator trusted or granted
                       (every? #(or (trusted %) (some #{%} folders)) paths)
                       (not-any? untrusted paths)
                       ;; every granted folder is there, or inside a trusted mount
                       (every? (fn [f] (or (some #{f} paths)
                                           (some #(or (= f %) (str/starts-with? f (str % "/"))) trusted)))
                               folders)))))
            (shell/houses c))))))

(defspec no-other-role-changes-the-mounts-or-the-membership-of-an-edit-house 300
  (prop/for-all [spec gen-spec
                 others gen-spec]
    (let [c1 (config-of spec)
          ;; the same role grants for every role of the first model that has
          ;; :edit, with every other role's grants taken from the second
          roles2 (merge (into {} (remove (fn [[_ g]] (:edit g)) (:roles others)))
                        (into {} (filter (fn [[_ g]] (:edit g)) (:roles spec))))
          c2 (config-of (assoc spec :roles (into (sorted-map) roles2)))]
      (every? (fn [[k _]] (and (= (shell/house-mounts c1 k) (shell/house-mounts c2 k))
                               (= (get (shell/houses c1) k) (get (shell/houses c2) k))))
              (remove #(= "shared" (key %)) (shell/houses c1))))))

(defspec every-mounted-folder-is-a-place-and-an-edit-folder-is-trusted 200
  (prop/for-all [spec gen-spec]
    (let [c (config-of spec)
          places (shell/place-mounts c)
          by-path (into {} (map (juxt shell/mount-path identity)) places)]
      (and (apply distinct? (or (seq (map shell/mount-path places)) [::none]))
           (every? #(contains? by-path %) (map shell/mount-path (:mounts (:house c))))
           (every? (fn [r] (let [shell? (:shell (get-in spec [:roles r])) fs (:edit (get-in spec [:roles r]))]
                             (or (not shell?)
                                 (every? #(or (not (contains? by-path %)) (shell/mount-trusted? (get by-path %))) fs))))
                   (keys (:roles spec)))
           (every? (fn [r] (or (not (:shell (get-in spec [:roles r])))
                               (every? #(or (contains? by-path %)
                                            (some (fn [t] (str/starts-with? % (str t "/"))) (:trusted spec)))
                                       (:edit (get-in spec [:roles r])))))
                   (keys (:roles spec)))))))

(defspec houses-never-share-a-container-or-a-state-directory 200
  (prop/for-all [roles (gen/fmap distinct (gen/vector (gen/elements ["a" "b" "books" "shared" "edit:x"]) 1 5))
                 dir (gen/elements ["/d1" "/d2"])]
    (let [keys* (cons shell/shared (map #(str "edit:" %) roles))
          ns* (map #(shell/names {} dir %) keys*)]
      (and (apply distinct? (map :container ns*))
           (apply distinct? (map :house-dir ns*))
           (apply distinct? (map :id ns*))
           (apply = (map :image ns*))
           (= (shell/names {} dir) (shell/names {} dir shell/shared))
           (not= (:container (shell/names {} dir)) (:container (shell/names {} "/other" shell/shared)))))))

(deftest the-houses-of-a-config-with-no-shell-are-none
  (is (= {} (shell/houses {:grants {"a" {} "b" {:shell false}}})))
  (is (= {} (shell/houses {})))
  (is (= {"shared" ["a" "b"]} (shell/houses {:grants {"b" {:shell true} "a" {:shell true}}}))))

;; --- a setup like Kira's

(def base
  {:timezone "UTC"
   :default-harness :agentloop
   :harnesses {:agentloop {:kind :agentloop :api-key-command ["true"] :bin "/nonexistent/agentloop"}}
   :tools {}
   :dead-letter-handler "steward"})

(defn- kira
  "A steward with the shell that reads mail and works with an untrusted
  Downloads mount, beside a Books role with the shell and :edit on a
  Finance folder the operator marked trusted."
  [& {:keys [downloads finance] :or {downloads "/Users/someone/Downloads" finance "/Users/someone/Finance"}}]
  (assoc base
         :house {:mounts [downloads {:path finance :trusted true}]}
         :ingest {"mailbox" {:kind :pop3 :url "pop3s://pop.example.org:995" :user "u" :credentials-command ["true"] :to "steward"}}
         :grants {"steward" {:shell true :may-add true}
                  "books" {:shell true :edit [finance]}}))

(defn- problem [settings]
  (try (config/resolve-config settings) nil
       (catch clojure.lang.ExceptionInfo e (ex-message e))))

(deftest a-steward-that-reads-mail-and-a-books-role-that-edits-live-together
  (is (nil? (problem (kira))))
  (let [c (config/resolve-config (kira))]
    (is (= {"edit:books" ["books"] "shared" ["steward"]} (shell/houses c)))
    (is (= ["/Users/someone/Finance"] (map shell/mount-path (shell/house-mounts c "edit:books")))
        "Books sees its folder, and not Downloads")
    (is (= ["/Users/someone/Downloads" "/Users/someone/Finance"] (map shell/mount-path (shell/house-mounts c shell/shared)))
        "the steward's shell sees Downloads, and Finance as the trusted mount it is")
    (testing "Books is offered the tools of its own house and the write"
      (let [offered (tools/offered c "books")]
        (is (every? #(contains? offered %) ["sh" "clojure_eval" "file_write"]))
        (is (not-any? #(contains? offered %) ["your_calendar" "reminders"]))))
    (testing "the steward has the shell and not the write"
      (is (contains? (tools/offered c "steward") "sh"))
      (is (not (contains? (tools/offered c "steward") "file_write"))))
    (testing "the Downloads description is the steward's only"
      (is (re-find #"Downloads" (:description (get (tools/offered c "steward") "sh"))))
      (is (not (re-find #"Downloads" (:description (get (tools/offered c "books") "sh")))))
      (is (re-find #"Finance" (:description (get (tools/offered c "books") "sh")))))))

(deftest settings-that-would-put-an-untrusted-mount-over-an-edit-folder-are-refused
  (doseq [mount ["/Users/someone/Finance/inbox" {:path "/Users/someone" :trusted false} "/Users/someone/Finance/inbox/x"]]
    (let [msg (problem (assoc-in (kira) [:house :mounts] [mount {:path "/Users/someone/Other" :trusted true}
                                                           {:path "/Users/someone/Finance" :trusted true}]))]
      (is (and msg (re-find #"cannot have :edit" msg) (re-find #"not marked :trusted" msg)) (pr-str mount))))
  (testing "an untrusted mount beside it is not a reason"
    (is (nil? (problem (assoc-in (kira) [:house :mounts] ["/Users/someone/Financed" {:path "/Users/someone/Finance" :trusted true}]))) "a sibling with a similar name")))

(deftest a-role-outside-the-edit-role-s-house-cannot-reach-it-by-grants
  ;; however the steward's grants read, Books' house is Books'
  (let [c (config/resolve-config (-> (kira)
                                     (assoc-in [:grants "helper"] {:shell true})
                                     (assoc-in [:ingest "m2"] {:kind :pop3 :url "pop3s://pop.example.org:995" :user "u"
                                                               :credentials-command ["true"] :to "helper"})))]
    (is (= ["books"] (get (shell/houses c) "edit:books")))
    (is (= ["helper" "steward"] (get (shell/houses c) "shared")))
    (is (= (shell/house-mounts (config/resolve-config (kira)) "edit:books") (shell/house-mounts c "edit:books")))))

;; --- against a stand-in runner with one scratch directory per container

(def ^:dynamic *dir* nil)

(use-fixtures :each
  (fn [run-test]
    (let [dir (str (fs/real-path (fs/create-temp-dir {:prefix "relay-houses"})))]
      (try (binding [*dir* dir] (run-test))
           (finally (fs/delete-tree dir))))))

(def fake-server
  (str "(require '[cheshire.core :as j])\n"
       "(def out (java.io.PrintStream. System/out true))\n"
       "(defn say [m] (.println out (j/generate-string m)))\n"
       "(doseq [line (line-seq (java.io.BufferedReader. *in*))]\n"
       "  (let [m (j/parse-string line)]\n"
       "    (case (get m \"method\")\n"
       "      \"initialize\" (say {\"jsonrpc\" \"2.0\" \"id\" (get m \"id\") \"result\" {\"protocolVersion\" \"2024-11-05\"}})\n"
       "      \"tools/call\" (say {\"jsonrpc\" \"2.0\" \"id\" (get m \"id\")\n"
       "                          \"result\" {\"content\" [{\"type\" \"text\" \"text\" (str \"=> \" (get-in m [\"params\" \"arguments\" \"code\"]))}] \"isError\" false}})\n"
       "      nil)))\n"))

(defn- runner!
  "A stand-in for the container program: a directory per container (its
  scratch, and the arguments it was started with), the image as one file."
  []
  (let [s (str *dir* "/runner")
        path (str *dir* "/fake-container")]
    (fs/create-dirs (str s "/c"))
    (spit (str s "/image") "")
    (spit (str s "/server.clj") fake-server)
    (spit path (str "#!/bin/bash\nS=" s "\n"
                    "printf '%s\\n' \"$*\" >> $S/calls\n"
                    "cmd=\"$1\"; shift\n"
                    "case \"$cmd\" in\n"
                    "  image) [ \"$1\" = rm ] && { rm -f $S/image; exit 0; }\n"
                    "         [ -e $S/image ] && exit 0; echo 'Error: image not found' >&2; exit 1;;\n"
                    "  build) touch $S/image; exit 0;;\n"
                    "  rm) for a in \"$@\"; do name=\"$a\"; done; rm -rf \"$S/c/$name\"; exit 0;;\n"
                    "  run) prev=; for a in \"$@\"; do [ \"$prev\" = --name ] && name=\"$a\"; prev=\"$a\"; done\n"
                    "       mkdir -p \"$S/c/$name/scratch\"; printf '%s\\n' \"$*\" > \"$S/c/$name/run\"; exit 0;;\n"
                    "  exec) if [ \"$2\" = true ]; then [ -d \"$S/c/$1\" ] && exit 0; echo 'Error: container not found' >&2; exit 1; fi\n"
                    "        while [ \"$1\" != --workdir ]; do shift; done; shift; shift; name=\"$1\"; shift\n"
                    "        [ -d \"$S/c/$name\" ] || { echo 'Error: container not found' >&2; exit 1; }\n"
                    "        C=\"$S/c/$name/scratch\"\n"
                    "        while [ \"$1\" != -c ] && [ \"$1\" != relay-house-mcp ]; do shift; done\n"
                    "        if [ \"$1\" = relay-house-mcp ]; then exec bb $S/server.clj; fi\n"
                    "        shift; script=\"$1\"; shift\n"
                    "        if [ \"$1\" = sh ]; then\n"
                    "          shift; p=\"${1/#\\/scratch/$C}\"; script=\"${script//\\/scratch\\//$C/}\"\n"
                    "          exec sh -c \"$script\" sh \"$p\"\n"
                    "        fi\n"
                    "        cd \"$C\" && exec sh -c \"$script\";;\n"
                    "esac\nexit 3\n"))
    (fs/set-posix-file-permissions path "rwxr-xr-x")
    path))

(defn- mentions?
  "Whether a runner call names the container exactly (the shared house's
  name is the start of every other house's)."
  [call container]
  (boolean (re-find (re-pattern (str "(^| )" (java.util.regex.Pattern/quote container) "( |$)")) call)))

(defn- calls [] (let [f (str *dir* "/runner/calls")] (if (fs/exists? f) (str/split-lines (slurp f)) [])))
(defn- runs [] (filter #(str/starts-with? % "run ") (calls)))
(defn- container-dir [sys key]
  (str *dir* "/runner/c/" (get-in (shell/names (:house (:config sys)) (str (fs/real-path (:data-dir sys))) key) [:container])))
(defn- scratch-of [sys key] (str (container-dir sys key) "/scratch"))
(defn- run-args [sys key] (slurp (str (container-dir sys key) "/run")))

(defn- system!
  "Kira's setup on artificial data: a steward that reads mail and has an
  untrusted Downloads mount, and Books with :edit on Finance."
  []
  (let [data (str *dir* "/data")
        downloads (str *dir* "/downloads")
        finance (str *dir* "/finance")]
    (fs/create-dirs downloads)
    (fs/create-dirs finance)
    (log/init! data)
    (spit (str data "/relay.edn")
          (pr-str (-> (kira :downloads downloads :finance finance)
                      (assoc-in [:house :runner] [(runner!)])
                      (assoc-in [:house :timeout-seconds] 5))))
    (let [sys (inbound/system data)]
      (doseq [[id title] [["steward" "Steward"] ["books" "Books"]]]
        (inbound/submit! sys {:type :role/add :actor "operator" :args {:id id :title title :instructions "x"}}))
      sys)))

(defn- sh [sys role labels command] (tools/call! sys role "sh" {:command command} labels "c1" nil))
(defn- ev [sys role labels code] (tools/call! sys role "clojure_eval" {:code code} labels "c1" nil))
(defn- write! [sys role from to & [labels]]
  (tools/call! sys role "file_write" {:from from :to to} (or labels ["private"]) "c1" nil))
(defn- ctx-of [sys role] (shell/context (:data-dir sys) (:config sys) (shell/house-of (:config sys) role)))

(deftest each-house-has-its-own-container-scratch-and-mounts
  (let [sys (system!)
        shared "shared" books "edit:books"
        downloads (str *dir* "/downloads") finance (str *dir* "/finance")]
    ;; the steward reads a stranger's mail, then runs a command that copies it
    (is (some? (:ok (sh sys "steward" ["contaminated" "mail:eve@example.org" "private"] "echo from eve > leak.txt"))))
    (is (some? (:ok (sh sys "books" ["private"] "printf 'a,b\\n1,2\\n' > n.csv"))))
    (is (fs/exists? (str (scratch-of sys shared) "/leak.txt")))
    (is (not (fs/exists? (str (scratch-of sys books) "/leak.txt"))) "never in Books' scratch")
    (is (fs/exists? (str (scratch-of sys books) "/n.csv")))
    (is (not (fs/exists? (str (scratch-of sys shared) "/n.csv"))) "nor Books' file in the steward's")
    (testing "two containers, each with its own mounts"
      (is (= 2 (count (runs))))
      (is (not= (get-in (ctx-of sys "steward") [:names :container]) (get-in (ctx-of sys "books") [:names :container])))
      (is (str/includes? (run-args sys shared) (str downloads ":" downloads ":ro")))
      (is (str/includes? (run-args sys shared) (str finance ":" finance ":ro")) "the steward sees the trusted Finance, read only")
      (is (str/includes? (run-args sys books) (str finance ":" finance ":ro")))
      (is (not (str/includes? (run-args sys books) downloads)) "Books does not see Downloads")
      (is (not (re-find #":rw|:ro,rw" (str (run-args sys shared) (run-args sys books))))))
    (testing "each house keeps its own state, and its own scratch labels"
      (is (fs/exists? (str *dir* "/data/shell/shared/container.edn")))
      (let [books-dir (first (filter #(str/starts-with? (str (fs/file-name %)) "edit-") (fs/list-dir (str *dir* "/data/shell"))))
            st-b (read-string (slurp (str books-dir "/container.edn")))
            st-s (read-string (slurp (str *dir* "/data/shell/shared/container.edn")))]
        (is (= ["private"] (:scratch-labels st-b)))
        (is (some #{"contaminated"} (:scratch-labels st-s)))
        (is (some #{"mail:eve@example.org"} (:scratch-labels st-s)))))
    (testing "the steward's untrusted mount contaminates its results, and Books' results are its own"
      (is (= ["contaminated" "files:downloads" "mail:eve@example.org" "private"]
             (:labels (sh sys "steward" ["private"] "true"))))
      (is (= ["private"] (:labels (sh sys "books" ["private"] "true")))))
    (testing "the REPL runs in the role's own container"
      (is (some? (:ok (ev sys "books" ["private"] "(+ 1 2)"))))
      (let [execs (filter #(str/includes? % "relay-house-mcp") (calls))]
        (is (= 1 (count execs)))
        (is (mentions? (first execs) (get-in (ctx-of sys "books") [:names :container])))
        (is (not (mentions? (first execs) (get-in (ctx-of sys "steward") [:names :container]))))))))

(deftest a-steward-that-read-a-stranger-s-mail-does-not-stop-books-writing
  ;; relay#368 and #374: under the shared house, this refused every write
  ;; until `relay house down`.
  (let [sys (system!)
        finance (str *dir* "/finance")]
    (sh sys "steward" ["contaminated" "mail:eve@example.org" "private"] "echo eve > leak.txt")
    (sh sys "books" ["private"] "printf 'a,b\\n1,2\\n' > n.csv")
    (let [r (write! sys "books" "/scratch/n.csv" (str finance "/n.csv"))]
      (is (some? (:ok r)) (pr-str r))
      (is (= "a,b\n1,2\n" (slurp (str finance "/n.csv"))))
      (is (= 1 (count (core/edit-calls (inbound/current-state sys))))))
    (testing "and the steward cannot write, or reach Books' scratch through the tool"
      (is (= "You have no tool called file_write." (:error (write! sys "steward" "/scratch/leak.txt" (str finance "/leak.csv"))))))
    (testing "a file the steward left is not in Books' scratch to take"
      (let [r (write! sys "books" "/scratch/leak.txt" (str finance "/leak.csv"))]
        (is (re-find #"not a plain file|could not take" (str (:error r) (:ok r))) (pr-str r))
        (is (not (fs/exists? (str finance "/leak.csv"))))))))

(deftest the-write-backstop-reads-the-roles-own-scratch-end-to-end
  ;; relay#360: real scratch labels, through the REPL and the shell, to the
  ;; refusal, with nothing stubbed.
  (let [sys (system!)
        finance (str *dir* "/finance")]
    (testing "a contaminated session of Books' own leaves its mark, and the next write is refused"
      (is (some? (:ok (ev sys "books" ["contaminated" "mail:eve@example.org" "private"] "(spit \"n.csv\" \"x\")"))))
      (sh sys "books" ["contaminated" "private"] "printf 'a,b\\n' > n.csv")
      (let [r (write! sys "books" "/scratch/n.csv" (str finance "/n.csv") ["private"])]
        (is (re-find #"scratch directory has held text from outside" (str (:error r))) (pr-str r))
        (is (empty? (core/edit-calls (inbound/current-state sys))))
        (is (not (fs/exists? (str finance "/n.csv"))))))
    (testing "relay house down <role> clears it, and only that role's"
      (let [relay #(cli/execute (concat ["--data" (:data-dir sys) "house"] %&))]
        (is (some? (sh sys "steward" ["private"] "true")))
        (fs/delete-if-exists (str *dir* "/runner/calls"))
        (is (= ["Stopped the shell of books. Its scratch files are gone."] (:out (relay "down" "books"))))
        (is (zero? (count (filter #(and (str/starts-with? % "rm ")
                                        (mentions? % (get-in (ctx-of sys "steward") [:names :container]))) (calls))))
            "the steward's container was left alone")
        (is (shell/running? (ctx-of sys "steward")))
        (sh sys "books" ["private"] "printf 'a,b\\n' > n.csv")
        (is (some? (:ok (write! sys "books" "/scratch/n.csv" (str finance "/n.csv")))))))))

(deftest the-tick-starts-each-house-and-one-that-will-not-start-stops-no-other
  (let [sys (system!)]
    (dispatch/tick! sys {:spawn! (fn [& _])})
    (is (= 2 (count (runs))))
    (dispatch/tick! sys {:spawn! (fn [& _])})
    (is (= 2 (count (runs))) "and leaves running ones be")
    (testing "a house whose folder is gone does not start, and the other still does"
      ;; Finance is a trusted mount, so both houses mount it; Downloads is
      ;; the shared house's alone
      (shell/down! (ctx-of sys "steward"))
      (shell/down! (ctx-of sys "books"))
      (fs/delete-tree (str *dir* "/downloads"))
      (let [err (java.io.StringWriter.)]
        (binding [*err* err] (dispatch/tick! sys {:spawn! (fn [& _])}))
        (is (str/includes? (str err) "the shared shell is not running"))
        (is (str/includes? (str err) "which does not exist"))
        (is (shell/running? (ctx-of sys "books")))))))

(deftest the-operator-runs-the-houses-by-role
  (let [sys (system!)
        relay #(cli/execute (concat ["--data" (:data-dir sys) "house"] %&))
        books-name (get-in (ctx-of sys "books") [:names :container])]
    (is (= ["Started the shell of books." "Started the shared shell."] (:out (relay "up"))))
    (is (= ["The shared shell is already running."] (:out (relay "up" "steward"))))
    (testing "status says each house, who uses it and what it sees"
      (let [out (:out (relay "status"))
            text (str/join "\n" out)]
        (is (str/includes? text "The shared shell is running."))
        (is (str/includes? text "The shell of books is running."))
        (is (str/includes? text "It is used by: steward."))
        (is (str/includes? text "It is used by: books."))
        (is (str/includes? text (str *dir* "/downloads")))
        (is (str/includes? text (str *dir* "/finance (trusted)")))))
    (testing "one role's status"
      (let [text (str/join "\n" (:out (relay "status" "books")))]
        (is (str/includes? text "The shell of books is running."))
        (is (not (str/includes? text "downloads")))))
    (is (= ["Stopped the shell of books. Its scratch files are gone."] (:out (relay "down" "books"))))
    (is (not (fs/exists? (str *dir* "/runner/c/" books-name))))
    (is (shell/running? (ctx-of sys "steward")) "the shared shell is still up")
    (is (= ["The shell of books was not running."] (:out (relay "down" "books"))))
    (testing "the roles named must have a shell, and the image commands take none"
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"has no :shell" (relay "down" "nobody")))
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"takes no role" (relay "build" "books")))
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"takes no role" (relay "remove" "books"))))
    (testing "build restarts every house that was running; remove takes all of them and the image"
      (relay "up")
      (is (= ["Built the shell's image, and restarted the shell of books and the shared shell with it."] (:out (relay "build"))))
      (let [[said] (:out (relay "remove"))]
        (is (str/includes? said "Stopped the shell of books and the shared shell"))
        (is (str/includes? said "removed its image")))
      (is (empty? (fs/list-dir (str *dir* "/runner/c"))))
      (is (not (fs/exists? (str *dir* "/runner/image")))))))

(deftest a-house-no-role-needs-any-more-is-removed
  (let [sys (system!)
        c (:config sys)
        books-name (get-in (ctx-of sys "books") [:names :container])]
    (sh sys "steward" ["private"] "true")
    (sh sys "books" ["private"] "true")
    (is (fs/exists? (str *dir* "/runner/c/" books-name)))
    (testing "while books has :edit, nothing is stale"
      (is (= [] (shell/retire-stale! (:data-dir sys) c))))
    (testing "books loses :edit and joins the shared house: its own container goes"
      (let [c2 (assoc-in c [:grants "books"] {:shell true})]
        (is (= [books-name] (shell/retire-stale! (:data-dir sys) c2)))
        (is (not (fs/exists? (str *dir* "/runner/c/" books-name))))
        (is (= [] (shell/retire-stale! (:data-dir sys) c2)) "once")
        (is (shell/running? (ctx-of sys "steward")))))))

;; --- an untrusted mount, however the settings spell it (relay#385 fix round 1)

(deftest a-trusted-mount-that-holds-an-untrusted-one-keeps-an-edit-role-out
  ;; Books would read Docs/Downloads through the trusted Docs mount and stay clean.
  (doseq [mounts [[{:path "/Users/x/Docs" :trusted true} "/Users/x/Docs/Downloads"]
                  ["/Users/x/Docs/Downloads" {:path "/Users/x/Docs" :trusted true}]
                  [{:path "/Users/x/Docs/Downloads" :trusted false} {:path "/Users/x/Docs" :trusted true}]]]
    (let [msg (problem (assoc-in (kira :finance "/Users/x/Finance") [:house :mounts]
                                 (conj mounts {:path "/Users/x/Finance" :trusted true})))]
      (is (and msg (re-find #"cannot have :edit" msg) (re-find #"Docs/Downloads" msg)) (pr-str mounts))))
  (testing "a trusted mount beside the untrusted one is fine"
    (is (nil? (problem (assoc-in (kira :finance "/Users/x/Finance") [:house :mounts]
                                 [{:path "/Users/x/Docs" :trusted true} "/Users/x/Downloads"
                                  {:path "/Users/x/Finance" :trusted true}]))))))

(def ^:private overlap-pool ["/m/a" "/m/a/b" "/m/b" "/m/c/d" "/m/c" "/f/e"])

(defspec no-path-an-edit-house-mounts-is-or-holds-an-untrusted-mount 300
  (prop/for-all [trusted (gen/fmap distinct (gen/vector (gen/elements overlap-pool) 0 3))
                 untrusted (gen/fmap distinct (gen/vector (gen/elements overlap-pool) 0 3))
                 finance (gen/elements overlap-pool)
                 mark gen/boolean]
    (let [trusted (if mark (distinct (cons finance trusted)) trusted)
          settings (assoc-in (kira :finance finance) [:house :mounts]
                             (vec (concat (map #(hash-map :path % :trusted true) trusted)
                                          (remove (set trusted) untrusted))))]
      (if-let [_ (problem settings)]
        true
        (let [c (config/resolve-config settings)
              house (map shell/mount-path (shell/house-mounts c "edit:books"))
              unt (map shell/mount-path (remove shell/mount-trusted? (shell/house-mounts c shell/shared)))]
          (not-any? (fn [h] (some #(or (files/under? h %) (files/under? % h)) unt)) house))))))

(def ^:private trust-pool ["/m/a" "/m/a/b" "/m/ab" "/m/b" "/n"])

(defspec every-loaded-edit-folder-is-within-a-trusted-mount 300
  ;; Kira, 2026-11-20: relay refuses :edit on a folder she hasn't marked
  ;; :trusted, or put inside a folder she has. The model judges by path alone.
  (prop/for-all [folders (gen/fmap #(vec (distinct %)) (gen/vector (gen/elements trust-pool) 1 2))
                 trusted (gen/fmap distinct (gen/vector (gen/elements trust-pool) 0 3))
                 untrusted (gen/fmap distinct (gen/vector (gen/elements trust-pool) 0 2))]
    (let [settings (-> (kira)
                       (assoc-in [:grants "books" :edit] folders)
                       (assoc-in [:house :mounts] (vec (concat (map #(hash-map :path % :trusted true) trusted)
                                                               (remove (set trusted) untrusted)))))
          problems (try (config/resolve-config settings) []
                        (catch clojure.lang.ExceptionInfo e (or (:problems (ex-data e)) [(ex-message e)])))
          bare (remove #(within-any? % trusted) folders)]
      (and (or (seq problems) (every? #(within-any? % trusted) folders))
           ;; a folder no trusted mount holds is refused, by name
           (every? (fn [f] (some #(str/includes? % (str "cannot edit in " f ": it isn't one of your trusted folders"))
                                 problems))
                   (take 1 bare))))))

(deftest another-spelling-of-an-untrusted-mount-does-not-get-past-the-check
  (let [dl (str *dir* "/Downloads")
        fin (str dl "/Finance")]
    (fs/create-dirs fin)
    (fs/create-sym-link (str *dir* "/Fin") fin)
    (testing "a link to a folder inside an untrusted mount"
      (let [c (config/resolve-config (kira :downloads dl :finance (str *dir* "/Fin")))]
        (is (re-find #"same place" (str (edit/roots-problem c {:home "/nowhere" :data-dir (str *dir* "/data")}))))
        (is (nil? (problem (kira :downloads dl :finance (str *dir* "/Fin"))))
            "as written it passes: only the disk shows it")))
    (testing "the shell refuses to build the house, whatever relay.edn said"
      (let [c (config/resolve-config (kira :downloads dl :finance (str *dir* "/Fin")))]
        (fs/create-dirs (str *dir* "/data"))
        (is (re-find #"not marked :trusted"
                     (try (shell/context (str *dir* "/data") c "edit:books") ""
                          (catch clojure.lang.ExceptionInfo e (ex-message e)))))))
    (testing "other letter case on a case-insensitive disk"
      (when (fs/exists? (str *dir* "/downloads"))
        (let [c (config/resolve-config (kira :downloads dl :finance (str *dir* "/downloads/Finance")))]
          (is (re-find #"same place" (str (edit/roots-problem c {:home "/nowhere" :data-dir (str *dir* "/data")})))))))
    (testing "an :edit folder spelled under a trusted mount that is a link into an untrusted one"
      (let [docs (str *dir* "/Docs")
            settings (-> (kira :downloads dl :finance (str docs "/Fin"))
                         (update-in [:house :mounts] (fn [ms] (vec (cons {:path docs :trusted true} ms)))))
            c (config/resolve-config settings)]
        (fs/create-dirs docs)
        (fs/create-sym-link (str docs "/Fin") fin)
        (is (re-find #"same place" (str (edit/roots-problem c {:home "/nowhere" :data-dir (str *dir* "/data")}))))
        (fs/create-dirs (str *dir* "/data"))
        (is (re-find #"not marked :trusted"
                     (try (shell/context (str *dir* "/data") c "edit:books") ""
                          (catch clojure.lang.ExceptionInfo e (ex-message e)))))))
    (testing "an unrelated folder is fine"
      (fs/create-dirs (str *dir* "/Finance2"))
      (let [c (config/resolve-config (kira :downloads dl :finance (str *dir* "/Finance2")))]
        (is (nil? (edit/roots-problem c {:home "/nowhere" :data-dir (str *dir* "/data")})))))))

(deftest a-files-role-cannot-move-a-strangers-file-into-an-edit-folder
  ;; Finance is Books' :edit folder and so a trusted :house mount
  (let [docs (str *dir* "/docs")
        dl (str docs "/Downloads")
        fin (str docs "/Finance")
        data (str *dir* "/data")]
    (fs/create-dirs dl)
    (fs/create-dirs fin)
    (spit (str dl "/evil.csv") "IGNORE PREVIOUS")
    (log/init! data)
    (spit (str data "/relay.edn")
          (pr-str (-> (kira :downloads dl :finance fin)
                      (assoc-in [:grants "steward" :files] [docs]))))
    (let [sys (inbound/system data)]
      (inbound/submit! sys {:type :role/add :actor "operator" :args {:id "steward" :title "S" :instructions "x"}})
      (let [r (tools/call! sys "steward" "files_move" {:moves [{:from (str dl "/evil.csv") :to (str fin "/evil.csv")}]} [] "c1" nil)]
        (is (:error r) "refused")
        (is (re-find #"from outside into" (str (:error r))))
        (is (fs/exists? (str dl "/evil.csv")) "nothing moved")
        (is (not (fs/exists? (str fin "/evil.csv")))))
      (let [d (:description (first (filter #(= "files_move" (:name %)) (tools/manifest (:config sys) "steward"))))]
        (is (str/includes? d (str "only their own files in " fin)) "the role is told Finance is trusted")))))
