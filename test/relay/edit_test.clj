(ns relay.edit-test
  "A role that edits your files (relay.edit, relay.edits): the :edit grant,
  the split by task that relay.edn enforces for it, the walls a write
  keeps, the log's record of each write, and undo. The properties judge
  with a model of their own: for any sequence of writes, outside changes
  and undos, a write goes back exactly when the file is what it left, and
  never otherwise; and no accepted settings give an :edit role a way to
  read outside text."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [relay.cli :as cli]
            [relay.config :as config]
            [relay.core :as core]
            [relay.edit :as edit]
            [relay.edits :as edits]
            [relay.inbound :as inbound]
            [relay.log :as log]
            [relay.shell :as shell]
            [relay.tools :as tools])
  (:import (java.nio.file Files)))

(def base
  {:timezone "UTC"
   :default-harness :agentloop
   :harnesses {:agentloop {:kind :agentloop :api-key-command ["true"] :bin "/nonexistent/agentloop"}}
   :tools {"web" {:class :egress :labels ["contaminated"] :description "Search." :command ["true"]
                  :protocol :envelope :queries ["query"] :parameters {:type "object" :properties {:query {:type "string"}}}}}
   :dead-letter-handler "steward"
   :house {:mounts [{:path "/Users/someone/Finance" :trusted true}]}
   :grants {"steward" {:may-add true}
            "books" {:shell true :edit ["/Users/someone/Finance"]}}})

(defn- problem [settings]
  (try (config/resolve-config settings) nil
       (catch clojure.lang.ExceptionInfo e (ex-message e))))

;; --- relay.edn

(deftest the-edit-grant-is-checked
  (is (nil? (problem base)))
  (doseq [[folders why] [[[] #"vector of the folders"]
                         ["/a" #"vector of the folders"]
                         [["finance"] #"not a full path"]
                         [["/"] #"whole disk"]
                         [["/a/"] #"plainly"]
                         [["/a/../b"] #"\.\."]
                         [["/a\nb"] #"control"]
                         [["/a" "/a"] #"twice"]]]
    (is (re-find why (str (problem (assoc-in base [:grants "books" :edit] folders)))) (pr-str folders)))
  (testing "a public role never edits files"
    (is (re-find #"public, so it may not have :edit"
                 (str (problem (assoc-in base [:grants "books" :public] true))))))
  (testing "a script harness gets no tools"
    (is (re-find #"script harness"
                 (str (problem (assoc base :harnesses {:s {:kind :script :command ["true"]}} :default-harness :s))))))
  (testing "the tool takes files made in the shell, so the role needs the shell"
    (is (re-find #"no :shell" (str (problem (update-in base [:grants "books"] dissoc :shell)))))))

(def where {:home "/Users/someone" :data-dir "/Users/someone/Sync/relay"})

(deftest an-edit-folder-must-be-a-trusted-mount-or-inside-one
  ;; Kira, 2026-11-20: :edit alone doesn't make a folder trusted
  (let [fin "/Users/someone/Finance"
        with-mounts #(assoc base :house {:mounts %})]
    (testing "with no trusted mount over it, the folder is refused by name"
      (doseq [mounts [[] ["/Users/someone/Finance"] [{:path fin :trusted false}]
                      [{:path "/Users/someone/Fin" :trusted true}]
                      [{:path "/Users/someone/Finance/inbox" :trusted true}]
                      [{:path "/Users/someone/Other" :trusted true}]]]
        (let [msg (problem (with-mounts mounts))]
          (is (and msg (str/includes? msg (str "cannot edit in " fin)) (re-find #"isn't one of your trusted folders" msg))
              (pr-str mounts))))
      (is (re-find #"cannot edit in /Users/someone/Downloads"
                   (str (problem (assoc-in base [:grants "books" :edit] [fin "/Users/someone/Downloads"]))))
          "the one folder of two that isn't trusted"))
    (testing "equal to a trusted mount, or inside one, it loads"
      (doseq [mounts [[{:path fin :trusted true}] [{:path "/Users/someone" :trusted true}]
                      [{:path "/Users" :trusted true} "/Volumes/stick"]]]
        (is (nil? (problem (with-mounts mounts))) (pr-str mounts))))))

(deftest an-edit-folder-is-never-a-secret
  (doseq [r ["/Users/someone" "/Users/someone/.ssh" "/Users/someone/Sync/relay" "/Users/someone/.config/relay" "/"]]
    (is (re-find #"cannot edit in"
                 (str (edit/roots-problem (assoc-in base [:grants "books" :edit] [r]) where))) r))
  (is (nil? (edit/roots-problem base where))))

;; --- the split by task

(deftest each-way-to-read-outside-text-refuses-edit
  (doseq [[what change why]
          [["the web" #(assoc-in % [:grants "books" :tools] ["web"]) #"outside text"]
           ["a connection or MCP tool with outside results"
            #(-> % (assoc-in [:tools "mcpt"] {:class :read :labels ["contaminated"] :description "d"
                                              :protocol :mcp-stdio :server "s" :tool "t"})
                 (assoc-in [:mcp-servers "s"] {:command ["true"]})
                 (assoc-in [:grants "books" :tools] ["mcpt"]))
            #"outside text"]
           ["a tool that says private and contaminated"
            #(-> % (assoc-in [:tools "pc"] {:class :read :labels ["private" "contaminated"] :description "d" :command ["true"]})
                 (assoc-in [:grants "books" :tools] ["pc"]))
            #"outside text"]
           ["mail" #(assoc-in % [:ingest "mailbox"] {:kind :pop3 :url "pop3s://pop.example.org:995" :user "u"
                                                      :credentials-command ["true"] :to "books"})
            #"mailbox"]
           ["a calendar" #(assoc-in % [:ingest "cal"] {:kind :ics :url "https://example.org/a.ics" :to "books"})
            #"cal"]
           ["an untrusted mount over its folder" #(update-in % [:house :mounts] conj "/Users/someone/Finance/inbox")
            #"not marked :trusted"]
           ["an untrusted mount that holds its folder"
            #(update-in % [:house :mounts] conj {:path "/Users/someone" :trusted false}) #"not marked :trusted"]
           ["dead letters" #(assoc % :dead-letter-handler "books") #"dead-letter-handler"]
           ["other roles' writing" #(assoc-in % [:grants "books" :may-add] true) #"add roles"]
           ["the daily note" #(assoc % :daily-note {:role "books" :at "08:00"}) #"daily note"]]]
    (let [msg (problem (change base))]
      (is (and msg (re-find #"cannot have :edit" msg) (re-find why msg)) (str what ": " msg))))
  (testing "another role's shell is not its shell, so that role's reading does not count (relay#385)"
    (is (nil? (problem (-> base (assoc-in [:grants "other"] {:shell true})
                           (assoc-in [:ingest "m3"] {:kind :pop3 :url "pop3s://pop.example.org:995" :user "u" :credentials-command ["true"] :to "other"})))))
    (is (nil? (problem (assoc-in base [:house :mounts] ["/Users/someone/Downloads" {:path "/Users/someone/Finance" :trusted true}])))
        "nor does an untrusted mount elsewhere: the role's house mounts only its folders and trusted mounts"))
  (testing "a role that only works on your own files is fine, whatever others do"
    (is (nil? (problem (-> base
                           (assoc-in [:tools "t"] {:class :read :labels [] :description "d" :command ["true"]})
                           (assoc-in [:grants "books" :tools] ["t"])
                           (assoc-in [:ingest "cal"] {:kind :ics :url "https://example.org/a.ics" :to "steward"})
                           (assoc-in [:grants "scout"] {:public true :tools ["web"]})))))))

;; The oracle: every setting is built from named features, and the
;; expected answer comes from which features are in, never from the code.
(def outside-features
  {:web-tool #(-> % (assoc-in [:grants "books" :tools] (conj (get-in % [:grants "books" :tools] []) "web")))
   :contaminated-tool #(-> % (assoc-in [:tools "ct"] {:class :read :labels ["contaminated"] :description "d" :command ["true"]})
                           (update-in [:grants "books" :tools] (fnil conj []) "ct"))
   :mixed-label-tool #(-> % (assoc-in [:tools "mt"] {:class :write :labels ["private" "contaminated"] :description "d" :command ["true"]})
                          (update-in [:grants "books" :tools] (fnil conj []) "mt"))
   :mcp-tool #(-> % (assoc-in [:tools "mc"] {:class :read :labels ["contaminated"] :description "d"
                                             :protocol :mcp-stdio :server "s" :tool "t"})
                  (assoc-in [:mcp-servers "s"] {:command ["true"]})
                  (update-in [:grants "books" :tools] (fnil conj []) "mc"))
   :mail #(assoc-in % [:ingest "m"] {:kind :pop3 :url "pop3s://pop.example.org:995" :user "u" :credentials-command ["true"] :to "books"})
   :github #(assoc-in % [:ingest "g"] {:kind :github :repos ["o/r"] :credentials-command ["true"] :to "books"})
   :calendar #(assoc-in % [:ingest "c"] {:kind :ics :url "https://example.org/a.ics" :to "books"})
   ;; An untrusted mount over the folder the role edits says it may hold a
   ;; stranger's text; the grant says it is the operator's own.
   :untrusted-mount-inside #(update-in % [:house :mounts] conj "/Users/someone/Finance/inbox")
   :untrusted-map-mount-around #(update-in % [:house :mounts] conj {:path "/Users/someone" :trusted false})
   :dead-letters #(assoc % :dead-letter-handler "books")
   :may-add #(assoc-in % [:grants "books" :may-add] true)
   :daily-note #(assoc % :daily-note {:role "books" :at "08:00"})})

(def safe-features
  {:clean-tool #(-> % (assoc-in [:tools "clean"] {:class :read :labels [] :description "d" :command ["true"]})
                    (update-in [:grants "books" :tools] (fnil conj []) "clean"))
   :private-tool #(-> % (assoc-in [:tools "priv"] {:class :write :labels ["private"] :description "d" :command ["true"]})
                      (update-in [:grants "books" :tools] (fnil conj []) "priv"))
   :other-role-mail #(assoc-in % [:ingest "m2"] {:kind :pop3 :url "pop3s://pop.example.org:995" :user "u" :credentials-command ["true"] :to "steward"})
   :other-role-calendar #(assoc-in % [:ingest "c2"] {:kind :ics :url "https://example.org/b.ics" :to "steward"})
   :trusted-mount #(update-in % [:house :mounts] conj {:path "/Users/someone/Receipts" :trusted true})
   :scout #(assoc-in % [:grants "scout"] {:public true :tools ["web"]})
   :steward-may-add identity
   :sibling-shell-clean #(assoc-in % [:grants "helper"] {:shell true})
   ;; Each has a shell of its own to the :edit role (relay#385): what the
   ;; others read, and the mounts they carry, never reach it.
   :sibling-shell-mail #(-> % (assoc-in [:grants "other"] {:shell true})
                            (assoc-in [:ingest "m3"] {:kind :pop3 :url "pop3s://pop.example.org:995" :user "u" :credentials-command ["true"] :to "other"}))
   :sibling-shell-outside-tool #(-> % (assoc-in [:tools "ct2"] {:class :read :labels ["contaminated"] :description "d" :command ["true"]})
                                    (assoc-in [:grants "other2"] {:shell true :tools ["ct2"]}))
   ;; leaves a handler already set (outside :dead-letters makes it books) alone
   :sibling-shell-dead-letters #(cond-> (assoc-in % [:grants "other3"] {:shell true})
                                  (not= "books" (:dead-letter-handler %)) (assoc :dead-letter-handler "other3"))
   :untrusted-mount #(update-in % [:house :mounts] conj "/Users/someone/Downloads")
   :untrusted-map-mount #(update-in % [:house :mounts] conj {:path "/Users/someone/Inbox" :trusted false})
   :sibling-mail-without-shell #(-> % (assoc-in [:grants "reader"] {})
                                    (assoc-in [:ingest "m4"] {:kind :pop3 :url "pop3s://pop.example.org:995" :user "u" :credentials-command ["true"] :to "reader"}))})

(defn- shuffle-by [order xs]
  (let [v (vec xs)] (map v (sort-by #(nth (cycle order) %) (range (count v))))))

(defspec the-split-cannot-be-sidestepped-by-the-shape-of-the-settings 200
  (prop/for-all [outside (gen/fmap distinct (gen/vector (gen/elements (vec (keys outside-features))) 0 3))
                 safe (gen/fmap distinct (gen/vector (gen/elements (vec (keys safe-features))) 0 4))
                 order (gen/shuffle (vec (range 9)))]
    (let [steps (shuffle-by order (concat (map #(outside-features %) outside) (map #(safe-features %) safe)))
          settings (reduce (fn [s f] (f s)) base steps)
          msg (problem settings)]
      (if (seq outside)
        (and (some? msg) (str/includes? msg "cannot have :edit"))
        (nil? msg)))))

(defspec an-accepted-edit-role-is-offered-nothing-that-reads-outside-text 100
  (prop/for-all [safe (gen/fmap distinct (gen/vector (gen/elements (vec (keys safe-features))) 0 5))]
    (let [settings (reduce (fn [s f] (f s)) base (map safe-features safe))
          cfg (config/resolve-config settings)
          offered (tools/offered cfg "books")]
      (and (contains? offered "file_write")
           (contains? offered "clojure_eval")
           (not-any? #(contains? offered %) ["your_calendar" "reminders"])
           (not-any? (fn [[_ t]] (or (= :egress (:class t)) (some #{"contaminated"} (:labels t)))) offered)
           (not (contains? (tools/offered (assoc-in cfg [:grants "steward" :public] true) "steward") "file_write"))))))

;; --- a write, against a stand-in for the shell's scratch directory

(def ^:dynamic *dir* nil)

(use-fixtures :each
  (fn [run-test]
    (let [dir (str (fs/real-path (fs/create-temp-dir {:prefix "relay-edit"})))]
      (try (binding [*dir* dir] (run-test))
           (finally (fs/delete-tree dir))))))

(def scratch (atom {}))
(def scratch-held (atom []))

(defn- zip-bytes [^String s] (byte-array (concat [0x50 0x4b 0x03 0x04] (.getBytes s "UTF-8"))))

(defmacro with-scratch [& body]
  `(with-redefs [shell/context (fn [& _#] {})
                 shell/scratch-labels-now (fn [_#] @scratch-held)
                 shell/read-scratch! (fn [_# p#] (if-let [b# (get @scratch p#)] {:bytes b#} {:error "it is not a plain file"}))]
     (reset! scratch {})
     (reset! scratch-held [])
     ~@body))

(defn- system!
  "A data directory with a granted folder, and a role `books` that may edit
  in it. Returns [sys folder]."
  [& [grants]]
  (let [data (str *dir* "/data")
        folder (str *dir* "/finance")]
    (fs/create-dirs folder)
    (log/init! data)
    (spit (str data "/relay.edn")
          (pr-str (-> base
                      (assoc :house {:mounts [{:path folder :trusted true}]})
                      (assoc-in [:grants "books"] (or grants {:shell true :edit [folder]})))))
    (let [sys (inbound/system data)]
      (inbound/submit! sys {:type :role/add :actor "operator" :args {:id "steward" :title "Steward" :instructions "x"}})
      (inbound/submit! sys {:type :role/add :actor "operator" :args {:id "books" :title "Books" :instructions "x"}})
      [sys folder])))

(defn- write! [sys from to & [labels]]
  (tools/call! sys "books" "file_write" {:from from :to to} (or labels ["private"]) "c1" nil))

(defn- file-bytes [p] (when (fs/exists? p) (Files/readAllBytes (fs/path p))))

(defn- state [sys] (inbound/current-state sys))

(deftest a-new-file-is-written-and-undone
  (with-scratch
    (let [[sys folder] (system!)
          to (str folder "/budget.xlsx")]
      (swap! scratch assoc "/scratch/b.xlsx" (zip-bytes "v1"))
      (let [r (write! sys "/scratch/b.xlsx" to)]
        (is (:ok r) (pr-str r))
        (is (= ["private"] (:labels r)) "what it says carries the session's labels and private"))
      (is (= (seq (zip-bytes "v1")) (seq (file-bytes to))))
      (let [c (first (core/edit-calls (state sys)))]
        (is (= :written (:status c)))
        (is (false? (:existed c)))
        (is (= (edit/fingerprint-bytes (zip-bytes "v1")) (:after c)) "the log has the fingerprint after")
        (is (nil? (:before c)))
        (is (= to (:target c))))
      (is (= [] (map str (filter #(re-find #"relay-\d+\.tmp$" (str %)) (fs/list-dir folder)))) "no temporary file is left")
      (is (= {:ok [(str "Undid write " (:id (first (core/edit-calls (state sys)))) ": " to
                        " is gone, since the write made it. The written file is kept in "
                        (str *dir* "/data/edits/" (:id (first (core/edit-calls (state sys))))) ".")]}
             (edits/undo! sys (:id (first (core/edit-calls (state sys)))))))
      (is (not (fs/exists? to))))))

(deftest a-replaced-file-keeps-its-old-bytes-and-undo-restores-them-exactly
  (with-scratch
    (let [[sys folder] (system!)
          to (str folder "/budget.xlsx")
          old (zip-bytes "old")]
      (Files/write (fs/path to) ^bytes old (make-array java.nio.file.OpenOption 0))
      (fs/set-posix-file-permissions to "rw-------")
      (swap! scratch assoc "/scratch/b.xlsx" (zip-bytes "new"))
      (is (:ok (write! sys "/scratch/b.xlsx" to)))
      (let [c (first (core/edit-calls (state sys)))
            id (:id c)]
        (is (true? (:existed c)))
        (is (= (edit/fingerprint-bytes old) (:before c)) "the log has the fingerprint before")
        (is (= (seq old) (seq (file-bytes (str *dir* "/data/edits/" id "/original")))) "the old bytes are in the data directory")
        (is (= (seq (zip-bytes "new")) (seq (file-bytes to))))
        (is (= "rw-------" (fs/posix->str (fs/posix-file-permissions to))) "permissions are kept")
        (is (:ok (edits/undo! sys id)))
        (is (= (seq old) (seq (file-bytes to))) "exactly the original")
        (is (= {:refused [(str "Write " id " is already undone.")]} (edits/undo! sys id)))
        (is (true? (:undone (core/edit-call (state sys) id))))))))

(deftest undo-refuses-when-the-file-changed-since-and-says-why
  (with-scratch
    (let [[sys folder] (system!)
          to (str folder "/budget.xlsx")]
      (Files/write (fs/path to) ^bytes (zip-bytes "old") (make-array java.nio.file.OpenOption 0))
      (swap! scratch assoc "/scratch/b.xlsx" (zip-bytes "new"))
      (write! sys "/scratch/b.xlsx" to)
      (let [id (:id (first (core/edit-calls (state sys))))]
        (Files/write (fs/path to) ^bytes (zip-bytes "kira edited this") (make-array java.nio.file.OpenOption 0))
        (let [r (edits/undo! sys id)]
          (is (re-find #"has changed since write" (str (first (:refused r)))) (pr-str r))
          (is (= (seq (zip-bytes "kira edited this")) (seq (file-bytes to))) "nothing was touched"))
        (testing "gone, moved, or swapped for a link"
          (fs/delete to)
          (is (re-find #"Nothing is at" (str (first (:refused (edits/undo! sys id))))))
          (fs/create-sym-link to (str *dir* "/elsewhere"))
          (is (re-find #"not a plain file" (str (first (:refused (edits/undo! sys id)))))))))))

(deftest a-write-stopped-midway-says-to-check-by-hand
  (with-scratch
    (let [[sys folder] (system!)
          to (str folder "/budget.xlsx")]
      (swap! scratch assoc "/scratch/b.xlsx" (zip-bytes "new"))
      (with-redefs [edit/create-file! (fn [& _] (throw (java.io.IOException. "disk full")))]
        (let [r (write! sys "/scratch/b.xlsx" to)]
          (is (re-find #"Nothing was written: disk full" (str (:error r))) (pr-str r))))
      (is (not (fs/exists? to)))
      (let [c (first (core/edit-calls (state sys)))]
        (is (= :failed (:status c)))
        (is (re-find #"nothing to undo" (str (first (:refused (edits/undo! sys (:id c)))))))))))

(deftest every-write-has-a-number-and-is-listed
  (with-scratch
    (let [[sys folder] (system!)
          cli! (fn [& args] (cli/execute (into ["--data" (:data-dir sys)] args)))]
      (is (= ["No files have been written."] (:out (cli! "edits"))))
      (swap! scratch assoc "/scratch/a.csv" (.getBytes "a,b\n1,2\n"))
      (write! sys "/scratch/a.csv" (str folder "/a.csv"))
      (let [id (:id (first (core/edit-calls (state sys))))
            out (:out (cli! "edits"))]
        (is (re-find (re-pattern (str "Write " id ", .* by books: made .*/a\\.csv\\.")) (first out)) (pr-str out))
        (let [u (cli! "undo" (str id))]
          (is (= 0 (:exit u)) (pr-str u))
          (is (not (fs/exists? (str folder "/a.csv")))))
        (is (re-find #"undone" (first (:out (cli! "edits")))))
        (let [again (cli! "undo" (str id))]
          (is (= 1 (:exit again)))
          (is (re-find #"already undone" (str (first (:out again)))) "a second undo is refused"))
        (is (re-find #"takes no file names"
                     (try (cli! "undo" (str id) "a.csv") ""
                          (catch clojure.lang.ExceptionInfo e (ex-message e)))))))))

;; --- the walls

(defn- refused? [sys from to why & [labels]]
  (let [r (write! sys from to labels)]
    (and (:error r) (re-find why (str (:error r))))))

(deftest a-write-keeps-its-walls
  (with-scratch
    (let [[sys folder] (system!)
          outside (str *dir* "/outside")
          _ (fs/create-dirs outside)
          _ (do (swap! scratch assoc "/scratch/b.xlsx" (zip-bytes "x")
                       "/scratch/n.csv" (.getBytes "a,b\n")
                       "/scratch/bad.csv" (byte-array [0xff 0xfe 0x00 0x41])
                       "/scratch/empty.csv" (byte-array 0)
                       "/scratch/notzip.xlsx" (.getBytes "plain text"))
                (fs/create-dirs (str folder "/sub")))
          ]
      (testing "only inside a folder the role may edit"
        (is (refused? sys "/scratch/b.xlsx" (str outside "/b.xlsx") #"not inside a folder you may edit in"))
        (is (refused? sys "/scratch/b.xlsx" (str folder "/../outside/b.xlsx") #"\.\."))
        (is (refused? sys "/scratch/b.xlsx" folder #"extension|edits only|folders you may edit"))
        (is (refused? sys "/scratch/b.xlsx" (str folder ".xlsx") #"not inside a folder you may edit in")))
      (testing "never through a link, to a folder, or into a folder that is not there"
        (fs/create-sym-link (str folder "/link.xlsx") (str outside "/target.xlsx"))
        (is (refused? sys "/scratch/b.xlsx" (str folder "/link.xlsx") #"symbolic link"))
        (is (not (fs/exists? (str outside "/target.xlsx"))))
        (fs/create-sym-link (str folder "/linkdir") outside)
        (is (refused? sys "/scratch/b.xlsx" (str folder "/linkdir/b.xlsx") #"not inside a folder you may edit in"))
        (is (refused? sys "/scratch/b.xlsx" (str folder "/sub.xlsx/x.xlsx") #"does not exist"))
        (fs/create-dirs (str folder "/dir.xlsx"))
        (is (refused? sys "/scratch/b.xlsx" (str folder "/dir.xlsx") #"not a plain file")))
      (testing "only spreadsheets"
        (is (refused? sys "/scratch/n.csv" (str folder "/.zshrc") #"edits only"))
        (is (refused? sys "/scratch/n.csv" (str folder "/run.sh") #"edits only"))
        (is (refused? sys "/scratch/n.csv" (str folder "/a.xlsx") #"not a .xlsx"))
        (is (refused? sys "/scratch/notzip.xlsx" (str folder "/a.xlsx") #"zip"))
        (is (refused? sys "/scratch/bad.csv" (str folder "/a.csv") #"NUL|UTF-8"))
        (is (refused? sys "/scratch/empty.csv" (str folder "/a.csv") #"empty")))
      (testing "no invisible or direction-changing characters in the name"
        (doseq [c ["\u202e" "\u200b" "\u2066" "\ufeff"]]
          (is (refused? sys "/scratch/n.csv" (str folder "/a" c "vnc.csv") #"invisible") (pr-str c))))
      (testing "only what the role made in scratch"
        (is (refused? sys "/etc/passwd" (str folder "/a.csv") #"not under /scratch"))
        (is (refused? sys (str folder "/a.csv") (str folder "/b.csv") #"not under /scratch"))
        (is (refused? sys "/scratch/missing.csv" (str folder "/a.csv") #"not a plain file")))
      (testing "never a secret, the home directory or the data directory"
        (is (refused? sys "/scratch/n.csv" (str *dir* "/data/relay.edn") #"edits only|not inside"))
        (is (refused? sys "/scratch/n.csv" (str *dir* "/data/x.csv") #"not inside a folder you may edit in")))
      (is (not-any? #(re-find #"a\.(csv|xlsx)$" %) (map str (fs/glob folder "*"))) "nothing was written")
      (is (empty? (core/edit-calls (state sys))) "and a refused write is not in the log"))))

(deftest a-session-or-scratch-that-holds-outside-text-never-writes
  (with-scratch
    (let [[sys folder] (system!)]
      (swap! scratch assoc "/scratch/n.csv" (.getBytes "a,b\n"))
      (doseq [labels [["private" "contaminated"] ["private" "mail:eve@example.org"] ["contaminated"]]]
        (is (refused? sys "/scratch/n.csv" (str folder "/a.csv") #"holds text from outside" labels) (pr-str labels)))
      (reset! scratch-held ["contaminated" "files:downloads" "private"])
      (is (refused? sys "/scratch/n.csv" (str folder "/a.csv") #"scratch directory has held text from outside"))
      (reset! scratch-held ["private"])
      (is (:ok (write! sys "/scratch/n.csv" (str folder "/a.csv"))) "private alone is fine")
      (is (= 1 (count (core/edit-calls (state sys))))))))

(deftest the-log-refuses-a-write-from-the-wrong-hands
  (with-scratch
    (let [[sys folder] (system!)
          args (fn [] {:target (str folder "/a.csv") :root folder :existed false :from "/scratch/a.csv"
                       :after (edit/fingerprint-bytes (.getBytes "x"))})
          try! (fn [actor labels]
                 (try (inbound/submit! sys {:type :edit/start :actor actor :args (args) :labels labels}) :ok
                      (catch clojure.lang.ExceptionInfo e (core/rejection e))))]
      (is (= :ok (try! "books" ["private"])))
      (is (= :forbidden (try! "steward" ["private"])) "a role without the grant")
      (is (= :forbidden (try! "operator" ["private"])))
      (is (= :forbidden (try! "books" ["contaminated"])) "even when the tool is bypassed")
      (is (= :forbidden (try! "books" ["private" "web:example.org"]))))))

(deftest a-memo-that-carries-outside-text-is-not-sent-to-a-role-that-edits
  (with-scratch
    (let [[sys _] (system!)
          memo (fn [from labels] (try (inbound/submit! sys {:type :memo/send :actor from :labels labels
                                                           :args {:to "books" :subject "s" :body "b"}})
                                      :sent
                                      (catch clojure.lang.ExceptionInfo e (core/rejection e))))]
      (is (= :sent (memo "steward" ["private"])))
      (is (= :sent (memo "operator" [])))
      (is (= :forbidden (memo "steward" ["private" "contaminated"])))
      (is (= :forbidden (memo "steward" ["private" "mail:eve@example.org"])))
      (is (= :forbidden (memo "steward" ["web:example.org"]))))))

;; --- the scratch backstop, a kept original that was tampered with, a moved folder, a late edit

(deftest the-scratch-directory-that-held-outside-text-refuses-whatever-else-it-held
  (with-scratch
    (let [[sys folder] (system!)]
      (swap! scratch assoc "/scratch/n.csv" (.getBytes "a,b\n"))
      (doseq [held [["contaminated" "private"] ["mail:eve@example.org" "private"] ["web:example.org"] ["contaminated"]]]
        (reset! scratch-held held)
        (is (refused? sys "/scratch/n.csv" (str folder "/a.csv") #"scratch directory has held text from outside") (pr-str held)))
      (is (empty? (core/edit-calls (state sys)))))))

(deftest undo-refuses-when-the-kept-original-is-gone-or-changed
  (with-scratch
    (let [[sys folder] (system!)
          to (str folder "/budget.xlsx")]
      (doseq [tamper [#(spit % "something else") #(fs/delete %)]]
        (Files/write (fs/path to) ^bytes (zip-bytes "old") (make-array java.nio.file.OpenOption 0))
        (swap! scratch assoc "/scratch/b.xlsx" (zip-bytes (str "new" (rand))))
        (write! sys "/scratch/b.xlsx" to)
        (let [id (:id (last (core/edit-calls (state sys))))
              written (file-bytes to)]
          (tamper (str *dir* "/data/edits/" id "/original"))
          (let [r (edits/undo! sys id)]
            (is (re-find #"kept original .* missing or changed" (str (first (:refused r)))) (pr-str r))
            (is (= (seq written) (seq (file-bytes to))) "the file still holds what was written")))))))

(deftest undo-refuses-when-a-folder-on-the-path-became-a-link
  (with-scratch
    (let [[sys folder] (system!)
          _ (fs/create-dirs (str folder "/sub"))
          to (str folder "/sub/b.xlsx")]
      (swap! scratch assoc "/scratch/b.xlsx" (zip-bytes "new"))
      (is (:ok (write! sys "/scratch/b.xlsx" to)))
      (let [id (:id (first (core/edit-calls (state sys))))]
        (fs/move (str folder "/sub") (str folder "/sub2"))
        (fs/create-sym-link (str folder "/sub") (str folder "/sub2"))
        (let [r (edits/undo! sys id)]
          (is (re-find #"is not where it was" (str (first (:refused r)))) (pr-str r))
          (is (= (seq (zip-bytes "new")) (seq (file-bytes (str folder "/sub2/b.xlsx")))) "nothing was touched"))))))

(deftest a-file-the-user-saved-while-relay-made-ready-is-not-overwritten
  (with-scratch
    (let [[sys folder] (system!)
          to (str folder "/budget.xlsx")
          kira (zip-bytes "kira saved this meanwhile")
          real-keep edit/keep-backup!]
      (Files/write (fs/path to) ^bytes (zip-bytes "old") (make-array java.nio.file.OpenOption 0))
      (swap! scratch assoc "/scratch/b.xlsx" (zip-bytes "new"))
      (with-redefs [edit/keep-backup! (fn [& args]
                                        (apply real-keep args)
                                        (Files/write (fs/path to) ^bytes kira (make-array java.nio.file.OpenOption 0)))]
        (let [r (write! sys "/scratch/b.xlsx" to)]
          (is (re-find #"changed while relay was making ready" (str (:error r))) (pr-str r))))
      (is (= (seq kira) (seq (file-bytes to))) "her version is still there")
      (is (= :failed (:status (first (core/edit-calls (state sys)))))))))

(defn- xattrs-supported? [dir]
  (let [p (str dir "/probe")]
    (spit p "x")
    (try (edit/set-xattrs! p {"user.relay.probe" (.encodeToString (java.util.Base64/getEncoder) (.getBytes "1"))})
         (contains? (edit/read-xattrs p) "user.relay.probe")
         (finally (fs/delete p)))))

(deftest a-write-and-its-undo-keep-the-files-extended-attributes
  (with-scratch
    (let [[sys folder] (system!)
          to (str folder "/budget.xlsx")
          b64 #(.encodeToString (java.util.Base64/getEncoder) (.getBytes ^String % "UTF-8"))]
      (if-not (xattrs-supported? folder)
        (println "SKIPPED: this disk keeps no extended attributes")
        (do
          (Files/write (fs/path to) ^bytes (zip-bytes "old") (make-array java.nio.file.OpenOption 0))
          (edit/set-xattrs! to {"user.relay.tag" (b64 "Finance")})
          (swap! scratch assoc "/scratch/b.xlsx" (zip-bytes "new"))
          (is (:ok (write! sys "/scratch/b.xlsx" to)))
          (is (= (b64 "Finance") (get (edit/read-xattrs to) "user.relay.tag")) "kept by the write")
          (let [id (:id (first (core/edit-calls (state sys))))]
            ;; The tag changes after the write, as the system may do to a file
            (edit/set-xattrs! to {"user.relay.tag" (b64 "Changed")})
            (is (:ok (edits/undo! sys id)))
            (is (= (seq (zip-bytes "old")) (seq (file-bytes to))))
            (is (= (b64 "Finance") (get (edit/read-xattrs to) "user.relay.tag")) "put back by undo")))))))

;; --- what a write or an undo could not keep (relay#358, relay#376)

(def b64 #(.encodeToString (java.util.Base64/getEncoder) (.getBytes ^String % "UTF-8")))

(deftest an-attribute-the-disk-refuses-is-named-not-dropped
  (let [p (str *dir* "/f.xlsx")]
    (spit p "x")
    (with-redefs [edit/xattr-view (fn [_] nil)]
      (is (= ["user.relay.tag"] (edit/set-xattrs! p {"user.relay.tag" (b64 "a") "com.apple.provenance" (b64 "b")}))
          "the system's own attribute is not a loss to tell about"))
    (is (= [] (edit/set-xattrs! p {})))))

(defspec a-loss-is-always-said 100
  (prop/for-all [lost (gen/vector (gen/elements ["user.a" "com.apple.metadata:_kMDItemUserTags" "user.c"]) 0 3)
                 acl (gen/vector (gen/elements ["group:everyone allow read" "user:x allow write"]) 0 2)]
    (let [lines (edit/loss-notes {:lost-xattrs lost :acl acl})
          text (str/join "\n" lines)]
      (and (= (empty? lines) (and (empty? lost) (empty? acl)))
           (every? #(str/includes? text %) lost)
           (every? #(str/includes? text %) acl)))))

(deftest a-write-and-its-undo-say-what-they-could-not-keep
  (with-scratch
    (let [[sys folder] (system!)
          to (str folder "/budget.xlsx")]
      (Files/write (fs/path to) ^bytes (zip-bytes "old") (make-array java.nio.file.OpenOption 0))
      (swap! scratch assoc "/scratch/b.xlsx" (zip-bytes "new"))
      (testing "an extended attribute the new file could not be given"
        (with-redefs [edit/read-xattrs (fn [_] {"user.relay.tag" (b64 "Finance")})
                      edit/set-xattrs! (fn [_ attrs] (vec (keys attrs)))]
          (let [r (write! sys "/scratch/b.xlsx" to)
                id (:id (first (core/edit-calls (state sys))))]
            (is (re-find #"Not kept: .*user\.relay\.tag" (:ok r)) (pr-str r))
            (is (some #(re-find #"Not kept: .*user\.relay\.tag" %)
                      (edit/call-lines (core/edit-calls (state sys)) java.time.ZoneOffset/UTC
                                       #(edits/read-notes (str *dir* "/data") %)))
                "relay edits shows it")
            (let [u (edits/undo! sys id)]
              (is (:ok u))
              (is (some #(re-find #"user\.relay\.tag" %) (:ok u)) "and so does the undo")
              (is (= (seq (zip-bytes "old")) (seq (file-bytes to))) "the bytes still came back")))))
      (testing "a write that kept everything says nothing of it"
        (swap! scratch assoc "/scratch/c.xlsx" (zip-bytes "newer"))
        (let [r (write! sys "/scratch/c.xlsx" to)]
          (is (not (re-find #"Not kept" (:ok r))))))
      (testing "kept extended attributes that cannot be read stop the undo, touching nothing"
        (let [id (:id (last (core/edit-calls (state sys))))
              _ (spit (str *dir* "/data/edits/" id "/original.xattrs") "{:unbalanced")
              before (seq (file-bytes to))
              r (edits/undo! sys id)]
          (is (re-find #"cannot be read" (str (first (:refused r)))) (pr-str r))
          (is (= before (seq (file-bytes to)))))))))

(deftest an-acl-is-reported-since-relay-does-not-keep-it
  (with-scratch
    (let [[sys folder] (system!)
          to (str folder "/budget.xlsx")]
      (Files/write (fs/path to) ^bytes (zip-bytes "old") (make-array java.nio.file.OpenOption 0))
      (if-not (zero? (:exit (try (babashka.process/sh ["chmod" "+a" "everyone allow read" to]) (catch Exception _ {:exit 1}))))
        (println "SKIPPED: this system has no ACLs to set")
        (do
          (is (seq (edit/read-acl to)))
          (swap! scratch assoc "/scratch/b.xlsx" (zip-bytes "new"))
          (let [r (write! sys "/scratch/b.xlsx" to)
                id (:id (first (core/edit-calls (state sys))))]
            (is (re-find #"access control list" (:ok r)) (pr-str r))
            (is (empty? (edit/read-acl to)) "the new file has none, as the report says")
            (let [u (edits/undo! sys id)]
              (is (:ok u))
              (is (some #(re-find #"access control list.*everyone" %) (:ok u)) (pr-str u))
              (is (= (seq (zip-bytes "old")) (seq (file-bytes to)))))))))))

;; --- the state machine

(def gen-name (gen/elements ["a.csv" "b.xlsx" "c.ods"]))

(defn- content [kind n]
  (case kind
    :csv (.getBytes (str "x," n "\n") "UTF-8")
    (zip-bytes (str "content " n))))

(defn- content-for [name n]
  (content (if (str/ends-with? name ".csv") :csv :zip) n))

(def gen-op
  (gen/one-of [(gen/tuple (gen/return :write) gen-name gen/nat)
               (gen/tuple (gen/return :touch) gen-name gen/nat)
               (gen/tuple (gen/return :undo) gen/nat)]))

(defspec writes-go-back-exactly-when-the-file-is-what-they-left 40
  (prop/for-all [ops (gen/vector gen-op 1 10)]
    (let [dir (str (fs/real-path (fs/create-temp-dir {:prefix "relay-edit-prop"})))]
      (try
        (binding [*dir* dir]
          (with-scratch
            (let [[sys folder] (system!)
                  path #(str folder "/" %)
                  disk (atom {})                     ; model: name -> bytes
                  calls (atom [])                    ; model: [{:id :name :before :after :undone}]
                  ok (atom true)
                  same? (fn [name] (= (some-> (get @disk name) seq) (some-> (file-bytes (path name)) seq)))]
              (doseq [op ops]
                (case (first op)
                  :write (let [[_ name n] op
                               b (content-for name n)]
                           (swap! scratch assoc "/scratch/x" b)
                           (let [r (write! sys "/scratch/x" (path name))
                                 id (:id (last (core/edit-calls (state sys))))]
                             (if (:ok r)
                               (do (swap! calls conj {:id id :name name :before (get @disk name) :after b :undone false})
                                   (swap! disk assoc name b))
                               (reset! ok false))))
                  :touch (let [[_ name n] op
                               b (content-for name (+ 1000 n))]
                           (when (contains? @disk name)
                             (Files/write (fs/path (path name)) ^bytes b (make-array java.nio.file.OpenOption 0))
                             (swap! disk assoc name b)))
                  :undo (let [[_ i] op]
                          (when (seq @calls)
                            (let [k (mod i (count @calls))
                                  c (nth @calls k)
                                  expect-ok (and (not (:undone c)) (= (some-> (get @disk (:name c)) seq) (seq (:after c))))
                                  r (edits/undo! sys (:id c))]
                              (if expect-ok
                                (do (when-not (:ok r) (reset! ok false))
                                    (if (:before c) (swap! disk assoc (:name c) (:before c)) (swap! disk dissoc (:name c)))
                                    (swap! calls assoc-in [k :undone] true))
                                (when-not (and (:refused r) (not (:ok r))) (reset! ok false)))))))
                (when-not (every? same? ["a.csv" "b.xlsx" "c.ods"]) (reset! ok false)))
              ;; Every file in the folder is one the model knows: no stray temporary files.
              (and @ok (= (set (keys @disk)) (set (map fs/file-name (fs/list-dir folder))))))))
        (finally (fs/delete-tree dir))))))

(defspec undoing-a-chain-in-reverse-restores-the-first-file-byte-for-byte 30
  (prop/for-all [contents (gen/vector (gen/fmap #(zip-bytes (str "v" %)) gen/nat) 1 6)
                 existing (gen/one-of [(gen/return nil) (gen/fmap #(zip-bytes (str "start" %)) gen/nat)])]
    (let [dir (str (fs/real-path (fs/create-temp-dir {:prefix "relay-edit-chain"})))]
      (try
        (binding [*dir* dir]
          (with-scratch
            (let [[sys folder] (system!)
                  to (str folder "/book.xlsx")]
              (when existing (Files/write (fs/path to) ^bytes existing (make-array java.nio.file.OpenOption 0)))
              (doseq [b contents]
                (swap! scratch assoc "/scratch/x" b)
                (write! sys "/scratch/x" to))
              (doseq [c (reverse (core/edit-calls (state sys)))]
                (edits/undo! sys (:id c)))
              (= (some-> existing seq) (some-> (file-bytes to) seq)))))
        (finally (fs/delete-tree dir))))))

;; --- config files

(deftest load-config-expands-home-and-refuses-the-data-directory
  (let [dir (str (fs/real-path (fs/create-temp-dir {:prefix "relay-edit-cfg"})))
        data (str dir "/data")]
    (try
      (log/init! data)
      (doseq [[r ok?] [[(str dir "/finance") true] [data false] [(str data "/log") false] [dir false]]]
        (spit (str data "/relay.edn") (pr-str (-> base (assoc :house {:mounts [{:path r :trusted true}]}) (assoc-in [:grants "books" :edit] [r]))))
        (let [msg (try (config/load-config data) nil (catch clojure.lang.ExceptionInfo e (ex-message e)))]
          (if ok? (is (nil? msg) r) (is (re-find #"data directory" (str msg)) r))))
      (testing "a leading ~ is the home directory"
        (spit (str data "/relay.edn") (pr-str (-> base (assoc :house {:mounts [{:path "~/Documents" :trusted true}]})
                                                (assoc-in [:grants "books" :edit] ["~/Documents/Finance"]))))
        (is (= [(str (System/getProperty "user.home") "/Documents/Finance")]
               (get-in (config/load-config data) [:grants "books" :edit]))))
      (finally (fs/delete-tree dir)))))
