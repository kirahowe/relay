(ns relay.firstrun-test
  "First run (decision 16): what relay asks a newcomer, and that it never
  overwrites a setup, never keeps the key, and starts the service only on a
  yes. The keychain, the key check and brew are stand-ins throughout: no
  test here reaches the real keychain, Anthropic or brew."
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check :as tc]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [relay.cli :as cli]
            [relay.config :as config]
            [relay.firstrun :as fr]
            [relay.firstrun-run :as run]
            [relay.inbound :as inbound]
            [relay.test-support :as support]))

(defn- check [n property]
  (let [result (tc/quick-check n property)]
    (is (:pass? result) (pr-str (select-keys result [:seed :shrunk :fail])))))

(def home "/Users/someone")

;; --- where a run stands

(defn- sit [facts]
  (fr/situation (merge {:home home :has-relay-edn? (constantly false)} facts)))

(deftest bare-relay-with-nothing-set-up-asks-where-to-keep-the-data-and-may-write-the-config
  (is (= {:mode :setup :dir nil :writes-config? true :offers-service? true}
         (sit {:config {:state :absent}}))))

(deftest a-config-that-names-the-data-is-kept-and-the-data-question-is-not-asked
  (is (= {:mode :setup :dir "/Users/someone/relay" :writes-config? false :offers-service? true}
         (sit {:config {:state :readable :data "~/relay"}})))
  (is (= {:mode :ready :dir "/d"}
         (sit {:config {:state :readable :data "/d"} :has-relay-edn? #{"/d"}}))))

(deftest an-explicit-data-directory-never-reads-or-writes-the-config-and-offers-no-service
  (is (= {:mode :setup :dir "/t/d" :writes-config? false :offers-service? false}
         (sit {:data "/t/d" :config {:state :absent}})))
  (is (= {:mode :ready :dir "/t/d"} (sit {:data "/t/d" :has-relay-edn? #{"/t/d"}}))))

(deftest a-config-that-names-no-data-blocks-first-run-and-is-never-rewritten
  (doseq [c [{:state :readable :data nil} {:state :readable :data " "} {:state :unreadable}]]
    (let [s (sit {:config c})]
      (is (= :blocked (:mode s)))
      (is (str/includes? (:why s) "never changes")))))

(deftest only-an-absent-config-with-no-data-given-is-ever-written
  (check 300
         (prop/for-all [data (gen/one-of [(gen/return nil) (gen/elements ["/a" "~/b"])])
                        state (gen/elements [:absent :readable :unreadable])
                        named (gen/elements [nil "" "/c" "~/d"])
                        has (gen/elements [true false])]
                       (let [s (sit {:data data :config {:state state :data named} :has-relay-edn? (constantly has)})]
                         (and (or (not (:writes-config? s))
                                  (and (nil? data) (= :absent state) (= :setup (:mode s))))
                              ;; A setup that exists is never set up again.
                              (or (not has) (= :ready (:mode s)) (= :blocked (:mode s)) (nil? (:dir s))))))))

;; --- the key

(deftest a-pasted-key-is-checked-for-shape-without-asking-anyone
  (is (nil? (fr/key-problem "sk-ant-api03-abcdefghijklmnopqrstuvwxyz")))
  (is (nil? (fr/key-problem "  sk-ant-api03-abcdefghijklmnopqrstuvwxyz\n")) "a paste's whitespace is trimmed")
  (is (fr/key-problem ""))
  (is (fr/key-problem "short"))
  (is (fr/key-problem "-sk-ant-api03-abcdefghijklmnopqrstuvwxyz") "never a leading dash")
  (is (fr/key-problem "sk-ant api03-abcdefghijklmnopqrstuvwxyz"))
  (is (fr/key-problem (str "sk-ant-api03-abcdefghijklmnopqrstuvwxyz" (char 0x202e) "x"))))

(deftest what-a-key-problem-says-never-holds-the-key
  (check 300
         (prop/for-all [k gen/string]
                       (let [secret (str "ZQXJsecret" k)
                             p (fr/key-problem (str secret " "))]
                         (or (nil? p) (and (string? p) (not (str/includes? p "ZQXJsecret"))))))))

;; --- the folder

(deftest a-typed-folder-becomes-an-absolute-normal-path
  (is (= "/Users/someone/relay" (fr/expand-path home "~/relay")))
  (is (= "/Users/someone/relay" (fr/expand-path home "  ~/relay/ ")))
  (is (= "/x/y" (fr/expand-path home "/x/z/../y")))
  (is (nil? (fr/expand-path home "relay")) "relative paths are refused")
  (is (nil? (fr/expand-path home "/")))
  (is (nil? (fr/expand-path home "")))
  (is (nil? (fr/expand-path home (str "/a" \newline "b")))))

(deftest every-path-expand-path-gives-is-absolute-and-without-dots
  (check 500
         (prop/for-all [s gen/string]
                       (let [p (fr/expand-path home s)]
                         (or (nil? p)
                             (and (str/starts-with? p "/") (not (str/includes? p "/../")) (not (str/ends-with? p "/..")) (not= "/" p)))))))

(deftest relay-only-keeps-its-data-where-nothing-of-the-users-is
  (is (nil? (fr/dir-problem :creatable)))
  (is (nil? (fr/dir-problem :empty)))
  (doseq [k [:has-relay :in-use :file :unwritable]]
    (is (string? (fr/dir-problem k)) (str k))))

(deftest the-suggestion-is-the-first-free-plain-name-in-the-home-folder
  (is (= "/Users/someone/relay" (fr/suggest-dir home (constantly true))))
  (is (= "/Users/someone/relay-data" (fr/suggest-dir home #(not= % "/Users/someone/relay"))))
  (is (= "/Users/someone/relay-2" (fr/suggest-dir home #{"/Users/someone/relay-2"}))))

;; --- the steps, with stand-in effects

(defn- ctx [sit & [extra]]
  (merge {:situation sit :home home :zone "America/Halifax" :suggested "/Users/someone/relay" :brew? true
          :agentloop nil :relay-tui nil}
         extra))

(def ask-everything {:mode :setup :dir nil :writes-config? true :offers-service? true})
(def sample-key "sk-test-abcdefghijklmnopqrstuvwxyz0123456789")

(defn- env
  "A stand-in env that records every call. `kinds` says what each path is."
  [calls & [{:keys [kinds key-ok? finish read-key]}]]
  {:check-key (fn [k] (swap! calls conj [:check k]) (if (or (nil? key-ok?) (key-ok? k)) {:ok true} {:problem "Anthropic did not accept that key. Check it, and paste it again."}))
   :store-key! (fn [k] (swap! calls conj [:store k]) {:ok true})
   :read-key (fn [] (swap! calls conj [:read]) (or read-key {:ok true}))
   :inspect-dir (fn [path] (swap! calls conj [:inspect path]) {:kind (get kinds path :creatable)})
   :finish! (fn [plan service?] (swap! calls conj [:finish plan service?])
              (or finish {:ok true :service (when service? :started)}))})

(defn- steps-of [state] (mapv name (:steps state)))

(deftest first-run-asks-exactly-the-key-the-folder-and-the-service
  (is (= ["key" "data" "service"] (steps-of (fr/start (ctx ask-everything)))))
  (is (= ["key" "service"] (steps-of (fr/start (ctx (assoc ask-everything :dir "/d"))))) "the folder is named already")
  (is (= ["key"] (steps-of (fr/start (ctx {:mode :setup :dir "/d" :offers-service? false})))))
  (is (= ["key" "data"] (steps-of (fr/start (ctx ask-everything {:brew? false})))) "no brew, no offer"))

(deftest the-whole-journey-writes-once-and-starts-the-service-only-on-a-yes
  (doseq [[answer started?] [["yes" true] ["no" false]]]
    (let [calls (atom [])
          e (env calls)
          s0 (fr/start (ctx ask-everything))
          {s1 :state p1 :problem} (run/answer e s0 "key" sample-key)
          {s2 :state p2 :problem} (run/answer e s1 "data" "")
          {s3 :state p3 :problem} (run/answer e s2 "service" answer)]
      (is (nil? p1))
      (is (= "data" (name (fr/current s1))))
      (is (nil? p2))
      (is (= "service" (name (fr/current s2))))
      (is (nil? p3))
      (is (fr/done? s3))
      (is (= [[:check sample-key] [:store sample-key]] (filterv (comp #{:check :store} first) @calls)))
      (let [[_ plan service?] (first (filter (comp #{:finish} first) @calls))]
        (is (= started? service?))
        (is (= "/Users/someone/relay" (:dir plan)) "an empty answer takes the suggestion"))
      (is (= 1 (count (filter (comp #{:finish} first) @calls))) "written once")
      (is (= (if started? "yes" "no") answer)))))

(deftest a-key-anthropic-refuses-is-said-plainly-and-nothing-is-stored
  (let [calls (atom [])
        e (env calls {:key-ok? (constantly false)})
        s0 (fr/start (ctx ask-everything))
        {:keys [state problem]} (run/answer e s0 "key" sample-key)]
    (is (str/includes? problem "did not accept"))
    (is (= "key" (name (fr/current state))) "still on the key")
    (is (not-any? (comp #{:store :finish} first) @calls))))

(deftest a-folder-that-is-not-free-is-refused-with-a-reason-and-asked-again
  (doseq [kind [:has-relay :in-use :file :unwritable]]
    (let [calls (atom [])
          e (env calls {:kinds {"/Users/someone/mine" kind}})
          s1 (:state (run/answer e (fr/start (ctx ask-everything)) "key" sample-key))
          {:keys [state problem]} (run/answer e s1 "data" "~/mine")]
      (is (string? problem) (str kind))
      (is (= "data" (name (fr/current state))))
      (is (not-any? (comp #{:finish} first) @calls)))))

(deftest an-answer-to-a-question-no-longer-asked-is-refused
  (let [e (env (atom []))
        s0 (fr/start (ctx ask-everything))
        {:keys [state problem]} (run/answer e s0 "service" "yes")]
    (is (some? problem))
    (is (= "key" (name (fr/current state))) "a late yes does not start the service")))

(deftest a-failed-write-says-why-and-the-service-is-not-started
  (let [calls (atom [])
        e (env calls {:finish {:problem "relay could not write its files"}})
        s (loop [st (fr/start (ctx {:mode :setup :dir "/d" :offers-service? false}))]
            (:state (run/answer e st "key" sample-key)))]
    (is (not (fr/done? s)))
    (is (= 1 (count (filter (comp #{:finish} first) @calls))))))

(deftest a-service-that-would-not-start-is-told-on-the-last-screen
  (let [e (env (atom []) {:finish {:ok true :service {:problem "brew took too long"}}})
        s1 (:state (run/answer e (fr/start (ctx (assoc ask-everything :dir "/d"))) "key" sample-key))
        s2 (:state (run/answer e s1 "service" "yes"))
        text (str/join " " (get (fr/screen s2 nil) "lines"))]
    (is (fr/done? s2))
    (is (str/includes? text "could not start"))
    (is (str/includes? text "only while relay-tui is open"))))

(deftest the-key-is-in-no-state-no-screen-and-no-problem-whatever-is-answered
  (check 200
         (prop/for-all [answers (gen/vector (gen/tuple (gen/elements ["key" "data" "service" "nope"])
                                                       (gen/one-of [(gen/return sample-key) gen/string-alphanumeric
                                                                    (gen/elements ["" "yes" "no" "~/x" "/etc"])]))
                                            1 12)]
                       (let [e (env (atom []) {:kinds {"/etc" :in-use}})
                             seen (atom [])
                             _ (reduce (fn [st [step v]]
                                         (let [{:keys [state problem]} (run/answer e st step v)]
                                           (swap! seen conj (pr-str state) (pr-str (fr/screen state problem)))
                                           state))
                                       (fr/start (ctx ask-everything)) (cons ["key" sample-key] answers))]
                         (not-any? #(str/includes? % sample-key) @seen)))))

(deftest the-config-relay-would-write-loads-and-leaves-the-config-file-alone-unless-new
  (let [state (-> (fr/start (ctx ask-everything {:agentloop "/opt/agentloop" :relay-tui "/opt/relay-tui"}))
                  (assoc-in [:answers :dir] "/Users/someone/relay"))
        {:keys [dir relay-edn config-edn] :as plan} (fr/plan state)
        settings (edn/read-string relay-edn)]
    (is (nil? (:problem plan)))
    (is (= "/Users/someone/relay" dir))
    (is (= {:data "/Users/someone/relay"} (edn/read-string config-edn)))
    (is (= ["security" "find-generic-password" "-s" "relay-anthropic" "-w"]
           (get-in settings [:harnesses :agentloop :api-key-command])) "the key is read from the keychain, never kept in a file")
    (is (= "America/Halifax" (:timezone settings)))
    (is (= ["/opt/relay-tui"] (:client settings)))
    (is (= {} (:tools settings)) "no web: no scout")
    (is (nil? (:config-edn (fr/plan (assoc-in state [:ctx :situation] {:mode :setup :dir "/d" :writes-config? false})))))
    (is (map? (config/resolve-config settings)))))

;; --- the main screen

(def steward {:id "steward"})

(deftest relay-is-alone-until-there-is-something-to-list
  (let [h #(fr/home (merge {:main-role "steward" :roster [steward] :threads [] :pages 0 :cards 0} %) ["Hi."])]
    (is (= {:alone? true :welcome ["Hi."]} (h {})))
    (is (= {:alone? true :welcome ["Hi."]} (h {:threads [{:kind :conversation :role "steward" :turns 0}]})))
    (is (= {:alone? true :welcome nil} (h {:threads [{:kind :conversation :role "steward" :turns 2}]})) "no welcome after the first turn")
    (is (false? (:alone? (h {:pages 1}))) "a page")
    (is (false? (:alone? (h {:cards 1}))) "a card on the board")
    (is (false? (:alone? (h {:threads [{:kind :conversation :role "steward" :turns 1} {:kind :conversation :role "steward" :turns 0}]}))) "a second thread")
    (is (false? (:alone? (h {:threads [{:kind :task :role "steward" :turns nil}]}))) "a task")
    (is (false? (:alone? (h {:roster [steward {:id "scout"}]}))) "a helper")
    (is (false? (:alone? (h {:roster []}))))))

(deftest the-welcome-is-the-resource-the-one-place-its-words-live
  (let [lines (fr/welcome-lines (slurp (clojure.java.io/resource "welcome.txt")))]
    (is (<= 4 (count lines) 8) "short")
    (is (every? #(not (str/blank? %)) lines))
    (is (some #(str/includes? % "page") lines))
    (is (some #(str/includes? % "calendar") lines))
    (is (some #(str/includes? % "web") lines))
    (is (some #(str/includes? % "spreadsheet") lines))
    (is (some #(str/includes? % "/setup") lines) "the bare first screen has no Settings line, so it names /setup")))

;; --- the files (a real temp directory, stand-in service)

(defn- tmp [] (str (fs/create-temp-dir {:prefix "relay-firstrun-"})))

(defn- finish-with [d {:keys [config-file service? existing-config start]}]
  (when existing-config (spit config-file existing-config))
  (let [state (-> (fr/start (ctx {:mode :setup :dir nil :writes-config? true :offers-service? true}))
                  (assoc-in [:answers :dir] (str d "/data")))
        plan (fr/plan state)
        started (atom 0)
        r (run/finish! plan service? config-file (fn [] (swap! started inc) (or start {:ok true})))]
    {:result r :started @started :plan plan}))

(deftest first-run-writes-the-settings-the-steward-and-then-the-config
  (let [d (tmp) cf (str d "/home/config.edn")
        {:keys [result started]} (finish-with d {:config-file cf :service? false})
        sys (inbound/system (str d "/data"))]
    (is (= {:ok true :service nil} result))
    (is (zero? started))
    (is (fs/exists? (str d "/data/relay.edn")))
    (is (= {:data (str d "/data")} (edn/read-string (slurp cf))))
    (is (= ["steward"] (vec (keys (:roles (inbound/current-state sys))))) "the steward, and no scout")
    (is (= "steward" (get-in sys [:config :dead-letter-handler])))))

(deftest the-service-starts-only-when-asked-to
  (let [d (tmp)]
    (is (= 1 (:started (finish-with d {:config-file (str d "/c.edn") :service? true}))))
    (let [d (tmp)]
      (is (zero? (:started (finish-with d {:config-file (str d "/c.edn") :service? false})))))
    (let [d (tmp) r (finish-with d {:config-file (str d "/c.edn") :service? true :start {:problem "brew took too long"}})]
      (is (= {:problem "brew took too long"} (get-in r [:result :service])) "said, and the setup stands")
      (is (fs/exists? (str d "/data/relay.edn"))))))

(deftest an-existing-config-file-is-never-overwritten
  (let [d (tmp) cf (str d "/home/config.edn")]
    (fs/create-dirs (str d "/home"))
    (let [{:keys [result]} (finish-with d {:config-file cf :service? false :existing-config "{:data \"/kept\"} ;; mine\n"})]
      (is (string? (:problem result)))
      (is (= "{:data \"/kept\"} ;; mine\n" (slurp cf)) "byte for byte"))))

(deftest an-existing-relay-edn-is-never-overwritten
  (let [d (tmp) cf (str d "/c.edn")]
    (fs/create-dirs (str d "/data"))
    (spit (str d "/data/relay.edn") ";; hers\n{}\n")
    (let [{:keys [result]} (finish-with d {:config-file cf :service? true})]
      (is (string? (:problem result)))
      (is (= ";; hers\n{}\n" (slurp (str d "/data/relay.edn"))))
      (is (not (fs/exists? cf)) "no config written for a setup that did not happen"))))

(deftest the-folder-inspection-tells-what-is-there
  (let [d (tmp)]
    (is (= :creatable (:kind (run/inspect-dir (str d "/new/deeper")))))
    (fs/create-dirs (str d "/empty"))
    (is (= :empty (:kind (run/inspect-dir (str d "/empty")))))
    (fs/create-dirs (str d "/full"))
    (spit (str d "/full/a.txt") "x")
    (is (= :in-use (:kind (run/inspect-dir (str d "/full")))))
    (fs/create-dirs (str d "/rel"))
    (spit (str d "/rel/relay.edn") "{}")
    (is (= :has-relay (:kind (run/inspect-dir (str d "/rel")))))
    (is (= :file (:kind (run/inspect-dir (str d "/full/a.txt")))))
    (is (= :unwritable (:kind (run/inspect-dir (str d "/full/a.txt/under")))))))

;; --- through the real command, over ACP, with stand-ins

(defn- converse
  "Runs `relay acp` as first run with stand-ins on a scratch directory, sends
  it each of `lines` (maps) and returns {:replies [maps] :raw stdout :err
  :dir}."
  [d lines & [extra-args]]
  (let [input (str/join "\n" (map json/generate-string lines))
        r @(p/process (into [support/relay-bin "acp" "--config-file" (str d "/home/config.edn") "--setup-stand-ins"] extra-args)
                      {:in (str input "\n") :out :string :err :string :dir d})]
    {:replies (mapv json/parse-string (remove str/blank? (str/split-lines (:out r))))
     :raw (:out r) :err (:err r) :exit (:exit r) :dir d}))

(defn- req [id method params] {"jsonrpc" "2.0" "id" id "method" method "params" params})

(deftest the-command-speaks-first-run-and-the-whole-journey-works-without-a-file-or-a-shell-command
  (let [d (tmp)
        data (str d "/mydata")
        {:keys [replies raw err exit]}
        (converse d [(req 1 "initialize" {"protocolVersion" 1})
                     (req 2 "_relay/setup" {})
                     (req 3 "_relay/setup/answer" {"step" "key" "value" "sk-nope-abcdefghijklmnopqrstuvwxyz"})
                     (req 4 "_relay/setup/answer" {"step" "key" "value" sample-key})
                     (req 5 "_relay/setup/answer" {"step" "data" "value" data})
                     (req 6 "_relay/setup/answer" {"step" "service" "value" "no"})])
        by (into {} (map (juxt #(get % "id") identity)) replies)]
    (is (zero? exit))
    (is (= 1 (get-in by [1 "result" "_meta" "relay/setup"])))
    (is (nil? (get-in by [1 "result" "_meta" "relay/hub"])) "not a hub: no role, nothing a role could say")
    (is (= "key" (get-in by [2 "result" "step"])))
    (is (= "secret" (get-in by [2 "result" "ask" "kind"])))
    (is (str/includes? (get-in by [3 "result" "problem"]) "did not accept") "refused, and still on the key")
    (is (= "key" (get-in by [3 "result" "step"])))
    (is (= "data" (get-in by [4 "result" "step"])))
    (is (str/starts-with? (get-in by [4 "result" "ask" "suggestion"]) "~/relay")
        "the suggestion is a plain folder name in the home folder")
    (is (= "service" (get-in by [5 "result" "step"])))
    (is (= "no" (get-in by [5 "result" "ask" "default"])) "the service starts only on a yes")
    (is (true? (get-in by [6 "result" "done"])))
    (is (some #(str/includes? % "only while relay-tui is open") (get-in by [6 "result" "lines"])) "a no is said on the last screen")
    (is (not-any? #(str/includes? % "in the background now") (get-in by [6 "result" "lines"])))
    (is (fs/exists? (str data "/relay.edn")))
    (is (= {:data data} (edn/read-string (slurp (str d "/home/config.edn")))))
    (testing "the key is on no screen, in no reply, in no file and in no output"
      (is (not (str/includes? raw sample-key)))
      (is (not (str/includes? err sample-key)))
      (is (not (str/includes? raw "sk-nope")))
      (doseq [f (fs/glob d "**" {:follow-links false}) :when (fs/regular-file? f)]
        (is (not (str/includes? (slurp (str f)) sample-key)) (str f))))))

(deftest a-method-that-is-not-setup-is-refused-and-writes-nothing
  (let [d (tmp)
        {:keys [replies]} (converse d [(req 1 "initialize" {})
                                       (req 2 "session/new" {"cwd" "/"})
                                       (req 3 "_relay/roles" {})
                                       (req 4 "_relay/setup/answer" {"step" 7 "value" "x"})])
        by (into {} (map (juxt #(get % "id") identity)) replies)]
    (is (= -32601 (get-in by [2 "error" "code"])))
    (is (= -32601 (get-in by [3 "error" "code"])))
    (is (= -32602 (get-in by [4 "error" "code"])))
    (is (not (fs/exists? (str d "/home"))))))

(deftest a-config-that-already-names-the-data-is-kept-and-only-the-key-and-service-are-asked
  (let [d (tmp) cf (str d "/home/config.edn") data (str d "/named")
        _ (fs/create-dirs (str d "/home"))
        mine (str "{:data " (pr-str data) "} ;; mine\n")
        _ (spit cf mine)
        {:keys [replies]} (converse d [(req 1 "initialize" {})
                                       (req 2 "_relay/setup" {})
                                       (req 3 "_relay/setup/answer" {"step" "key" "value" sample-key})
                                       (req 4 "_relay/setup/answer" {"step" "service" "value" "no"})])
        by (into {} (map (juxt #(get % "id") identity)) replies)]
    (is (= 2 (get-in by [2 "result" "of"])))
    (is (= "service" (get-in by [3 "result" "step"])))
    (is (true? (get-in by [4 "result" "done"])))
    (is (= mine (slurp cf)) "not a byte of her config changed")
    (is (fs/exists? (str data "/relay.edn")))))

(deftest a-config-with-no-data-in-it-stops-first-run-with-a-notice-and-is-left-alone
  (let [d (tmp) cf (str d "/home/config.edn")]
    (fs/create-dirs (str d "/home"))
    (spit cf "{:other 1}\n")
    (let [{:keys [replies]} (converse d [(req 1 "initialize" {}) (req 2 "_relay/setup" {})
                                         (req 3 "_relay/setup/answer" {"step" "key" "value" sample-key})])
          by (into {} (map (juxt #(get % "id") identity)) replies)]
      (is (= "blocked" (get-in by [2 "result" "step"])))
      (is (= "none" (get-in by [2 "result" "ask" "kind"])))
      (is (= "blocked" (get-in by [3 "result" "step"])) "an answer changes nothing")
      (is (= "{:other 1}\n" (slurp cf))))))

(deftest stand-ins-need-a-config-file-of-their-own
  (let [d (tmp)
        r @(p/process [support/relay-bin "acp" "--data" (str d "/x") "--setup-stand-ins"]
                      {:in "" :out :string :err :string :dir d})]
    (is (= 1 (:exit r)))
    (is (str/includes? (:err r) "--config-file"))
    (is (not (fs/exists? (str d "/x"))))))

(deftest a-data-directory-with-a-setup-opens-the-hub-not-first-run
  (let [d (tmp) data (str d "/data")
        _ (finish-with d {:config-file (str d "/c.edn") :service? false})
        ;; The hub closes when its client's input ends, so the client waits.
        line (json/generate-string (req 1 "initialize" {}))
        r @(p/process ["sh" "-c" (str "(echo '" line "'; sleep 2) | " support/relay-bin " acp --data " data
                                      " --run-dir " d)]
                      {:out :string :err :string :dir d})
        reply (json/parse-string (first (str/split-lines (:out r))))]
    (is (= 1 (get-in reply ["result" "_meta" "relay/hub"])))
    (is (nil? (get-in reply ["result" "_meta" "relay/setup"])))))

;; --- bare relay: the client runs first run, and the dashboard follows it

(defn- fake-client!
  "A client that records each launch's arguments in `log` and, on its first
  launch, makes `data` the data directory of a finished setup, as relay-tui
  does through relay: it copies `setup-dir` there."
  [d log setup-dir data]
  (let [path (str d "/fake-client")]
    (spit path (str "#!/bin/sh\n"
                    "echo \"$@\" >> " log "\n"
                    "if [ ! -e " d "/launched ]; then touch " d "/launched; "
                    (when setup-dir (str "cp -R " setup-dir "/. " data "/; "))
                    "fi\n"))
    (fs/set-posix-file-permissions path "rwxr-xr-x")
    path))

(deftest bare-relay-runs-the-client-on-first-run-and-opens-the-dashboard-once-setup-is-done
  (let [d (tmp) data (str d "/data") cf (str d "/home/config.edn") log (str d "/launches")
        made (str d "/made")
        client (str d "/fake-client")
        _ (let [state (-> (fr/start (ctx {:mode :setup :dir nil :writes-config? false :offers-service? false} {:relay-tui client}))
                          (assoc-in [:answers :dir] made))]
            (run/finish! (fr/plan state) false (str d "/unused.edn") (constantly {:ok true})))
        _ (fake-client! d log made data)
        r (binding [cli/*first-run-client* [client]]
            (cli/execute ["--data" data "--config-file" cf "--setup-stand-ins"]))
        launches (str/split-lines (slurp log))]
    (is (= 0 (:exit r)))
    (is (= 2 (count launches)) (str "first run, then the dashboard: " (pr-str launches)))
    (testing "first run runs relay acp with the options it must see"
      (is (str/includes? (first launches) (str "-- " support/relay-bin " acp --data " data " --config-file " cf " --setup-stand-ins")) (first launches)))
    (testing "the dashboard is the ordinary one, run with the same options"
      (is (str/includes? (second launches) (str "acp --data " data " --config-file " cf))))))

(deftest bare-relay-does-not-open-the-dashboard-when-first-run-was-quit
  (let [d (tmp) data (str d "/data") cf (str d "/home/config.edn") log (str d "/launches")
        client (fake-client! d log nil data)
        r (binding [cli/*first-run-client* [client]]
            (cli/execute ["--data" data "--config-file" cf "--setup-stand-ins"]))]
    (is (= 0 (:exit r)))
    (is (= 1 (count (str/split-lines (slurp log)))) "nothing was set up, so nothing to open")))

(deftest an-effect-that-throws-says-so-without-the-exception-or-the-key
  (let [e (assoc (env (atom [])) :check-key (fn [k] (throw (ex-info (str "boom " k) {:key k}))))
        {:keys [state problem]} (run/answer e (fr/start (ctx ask-everything)) "key" sample-key)]
    (is (string? problem))
    (is (not (str/includes? (str problem (pr-str state)) sample-key)))
    (is (= "key" (name (fr/current state))))))

;; --- fix round 1: no replaced key, no told folder in use, a default of no

(deftest the-service-question-starts-on-no
  (let [state (assoc (fr/start (ctx ask-everything)) :at 2)]
    (is (= "service" (get (fr/screen state nil) "step")))
    (is (= "no" (get-in (fr/screen state nil) ["ask" "default"])))))

(deftest a-run-interrupted-after-the-key-goes-on-from-the-stored-key
  (let [calls (atom [])
        e (env calls)
        s1 (:state (run/answer e (fr/start (ctx ask-everything)) "key" sample-key))]
    (is (= "data" (name (fr/current s1))) "the first run stops here, key stored")
    (reset! calls [])
    (let [s0 (fr/start (ctx ask-everything {:key-stored? true}))]
      (is (not (:blocked s0)))
      (is (= ["stored-key" "data" "service"] (steps-of s0)))
      (is (= "continue" (get-in (fr/screen s0 nil) ["ask" "kind"])))
      (let [{s1 :state p1 :problem} (run/answer e s0 "stored-key" "ok")
            {s2 :state} (run/answer e s1 "data" "")
            {s3 :state} (run/answer e s2 "service" "no")]
        (is (nil? p1))
        (is (fr/done? s3))
        (is (= [[:read]] (filterv (comp #{:read} first) @calls)))
        (is (not-any? (comp #{:store :check} first) @calls) "no key is stored or asked for")
        (is (= 1 (count (filter (comp #{:finish} first) @calls))))
        (is (not (str/includes? (pr-str s1) sample-key)))))))

(deftest the-stored-key-screen-asks-the-client-to-continue-not-to-end
  (let [s0 (fr/start (ctx ask-everything {:key-stored? true}))]
    (is (= "continue" (get-in (fr/screen s0 nil) ["ask" "kind"])))))

(deftest a-stored-key-anthropic-refuses-stops-at-a-notice-and-is-never-replaced
  (let [calls (atom [])
        e (env calls {:read-key {:rejected true}})
        {:keys [state]} (run/answer e (fr/start (ctx ask-everything {:key-stored? true})) "stored-key" "ok")]
    (is (:blocked state))
    (is (str/includes? (get-in (fr/screen state nil) ["lines" 0]) "never replaces"))
    (is (not-any? (comp #{:store :finish} first) @calls))))

(deftest a-stored-key-that-could-not-be-checked-is-tried-again
  (let [e (env (atom []) {:read-key {:problem "relay could not reach Anthropic."}})
        {:keys [state problem]} (run/answer e (fr/start (ctx ask-everything {:key-stored? true})) "stored-key" "ok")]
    (is (some? problem))
    (is (not (:blocked state)))
    (is (= "stored-key" (name (fr/current state))))))

(deftest a-told-folder-that-is-not-free-stops-first-run
  (doseq [kind [:in-use :relay-data :file :unwritable :has-relay]]
    (let [state (fr/start (ctx {:mode :setup :dir "/d" :writes-config? false :offers-service? false} {:dir-kind kind}))]
      (is (:blocked state) (str kind))
      (is (str/includes? (get-in (fr/screen state nil) ["lines" 0]) "/d"))))
  (doseq [kind [:creatable :empty nil]]
    (is (not (:blocked (fr/start (ctx {:mode :setup :dir "/d" :writes-config? false :offers-service? false} {:dir-kind kind})))))))

(deftest a-told-folder-is-shown-on-the-key-screen-and-an-asked-one-is-not
  (let [told (fr/screen (fr/start (ctx {:mode :setup :dir (str home "/x") :writes-config? false :offers-service? false})) nil)
        asked (fr/screen (fr/start (ctx ask-everything)) nil)]
    (is (some #(str/includes? % "~/x") (get told "lines")))
    (is (not-any? #(str/includes? % "keep its files in") (get asked "lines")))))

(deftest a-folder-with-a-log-and-no-settings-is-relay-data-not-free
  (let [d (tmp)]
    (fs/create-dirs (str d "/lost/log"))
    (is (= :relay-data (:kind (run/inspect-dir (str d "/lost")))))
    (is (some? (fr/dir-problem :relay-data)))))

(deftest the-keychain-is-never-told-to-update-an-item
  (is (not (str/includes? (slurp "src/relay/firstrun_run.clj") "add-generic-password -U"))
      "a plain add fails on an existing item, so a key is never replaced"))

(deftest the-config-file-is-read-as-absent-readable-or-unreadable
  (let [d (tmp)]
    (is (= {:state :absent} (run/config-state (str d "/none.edn"))))
    (spit (str d "/map.edn") "{:data \"/x\"}")
    (is (= {:state :readable :data "/x"} (run/config-state (str d "/map.edn"))))
    (spit (str d "/vec.edn") "[1 2]")
    (is (= {:state :unreadable} (run/config-state (str d "/vec.edn"))))
    (spit (str d "/bad.edn") "{:data")
    (is (= {:state :unreadable} (run/config-state (str d "/bad.edn"))))))

(deftest a-config-that-cannot-be-read-stops-first-run-and-nothing-is-written
  (doseq [text ["{:data" "[1 2]"]]
    (let [d (tmp) cf (str d "/home/config.edn")]
      (fs/create-dirs (str d "/home"))
      (spit cf text)
      (let [{:keys [replies]} (converse d [(req 1 "initialize" {}) (req 2 "_relay/setup" {})
                                           (req 3 "_relay/setup/answer" {"step" "key" "value" sample-key})])
            by (into {} (map (juxt #(get % "id") identity)) replies)]
        (is (= "blocked" (get-in by [2 "result" "step"])) text)
        (is (= "blocked" (get-in by [3 "result" "step"])) "an answer changes nothing")
        (is (= text (slurp cf)) "byte for byte")
        (is (= ["home"] (mapv fs/file-name (fs/list-dir d))) "no data folder was made")))))

(deftest a-data-flag-on-a-folder-in-use-stops-first-run-and-writes-nothing
  (doseq [[label prep] [["other files" (fn [dir] (spit (str dir "/notes.md") "mine"))]
                        ["a log and no relay.edn" (fn [dir] (fs/create-dirs (str dir "/log")) (spit (str dir "/log/x") "1"))]]]
    (let [d (tmp) data (str d "/data")]
      (fs/create-dirs data)
      (prep data)
      (let [before (set (map str (fs/glob data "**")))
            {:keys [replies]} (converse d [(req 1 "initialize" {}) (req 2 "_relay/setup" {})
                                           (req 3 "_relay/setup/answer" {"step" "key" "value" sample-key})]
                                        ["--data" data])
            by (into {} (map (juxt #(get % "id") identity)) replies)]
        (is (= "blocked" (get-in by [2 "result" "step"])) label)
        (is (= "blocked" (get-in by [3 "result" "step"])) label)
        (is (not (fs/exists? (str data "/relay.edn"))) label)
        (is (= before (set (map str (fs/glob data "**")))) label)))))

(deftest a-config-that-names-a-folder-in-use-stops-first-run
  (let [d (tmp) cf (str d "/home/config.edn") data (str d "/named")]
    (fs/create-dirs (str d "/home"))
    (fs/create-dirs data)
    (spit (str data "/a.md") "mine")
    (spit cf (str "{:data " (pr-str data) "}"))
    (let [{:keys [replies]} (converse d [(req 1 "initialize" {}) (req 2 "_relay/setup" {})])
          by (into {} (map (juxt #(get % "id") identity)) replies)]
      (is (= "blocked" (get-in by [2 "result" "step"])))
      (is (not (fs/exists? (str data "/relay.edn")))))))


(deftest first-run-over-a-stored-key-goes-on-and-asks-for-no-key
  (let [d (tmp) cf (str d "/c.edn")
        e (run/stand-in-env cf {:key-stored? true})
        sit {:mode :setup :dir nil :writes-config? true :offers-service? true}
        state (fr/start (run/context e sit))
        out (java.io.ByteArrayOutputStream.)
        in (java.io.ByteArrayInputStream.
            (.getBytes (str (json/generate-string (req 1 "_relay/setup" {})) "\n"
                            (json/generate-string (req 2 "_relay/setup/answer" {"step" "stored-key" "value" "ok"})) "\n")))]
    (run/serve! e state in out)
    (let [replies (mapv json/parse-string (remove str/blank? (str/split-lines (str out))))]
      (is (= ["stored-key" "data"] (mapv #(get-in % ["result" "step"]) replies)))
      (is (not (fs/exists? cf))))))

(deftest a-stand-in-run-suggests-a-folder-beside-its-config-never-the-real-home
  ;; Pressing Enter on the suggestion in a stand-in walk once meant writing a
  ;; fake setup into the real ~/relay.
  (let [d (tmp) cf (str d "/home/c.edn")
        e (run/stand-in-env cf)
        ctx (run/context e {:mode :setup :dir nil :writes-config? true :offers-service? true})
        real-home (System/getProperty "user.home")]
    (is (str/starts-with? (:suggested ctx) (str (fs/absolutize (str d "/home")) "/")) (:suggested ctx))
    (is (not (str/starts-with? (:home ctx) real-home)) (:home ctx))))
