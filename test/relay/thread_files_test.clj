(ns relay.thread-files-test
  "The edges of threads: a conversation named by one model call through the
  harness (a stand-in script, never a live model), and a thread's run read
  from the files agentloop kept. A throwaway data directory, artificial
  data."
  (:require [babashka.fs :as fs]
            [cheshire.core :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [relay.core :as core]
            [relay.inbound :as inbound]
            [relay.log :as log]
            [relay.spend]
            [relay.test-support :as support]
            [relay.thread-files :as thread-files]
            [relay.threads :as threads]))

(def ^:dynamic *dir* nil)
(def ^:dynamic *sys* nil)

(defn- script! [path body]
  (spit path (str "#!/bin/sh\n" body "\n"))
  (fs/set-posix-file-permissions path "rwxr-xr-x")
  (str path))

(defn- data [] (str *dir* "/data"))
(defn- state [] (inbound/current-state *sys*))

(defn- stand-in!
  "The model: prints this title, and counts its calls in a file."
  [title]
  (script! (str *dir* "/harness")
           (str "echo x >> \"" *dir* "/calls\"\n"
                "cat > \"" *dir* "/prompt\"\n"
                "printf '%s\\n' '" title "'")))

(use-fixtures :each
  (fn [run-test]
    (let [dir (str (fs/create-temp-dir {:prefix "relay-thread-files"}))]
      (binding [*dir* dir]
        (try (log/init! (data))
             (spit (str (data) "/relay.edn")
                   (pr-str {:timezone "UTC" :default-harness :fake
                            :harnesses {:fake {:kind :script :command [(str dir "/harness")]}}}))
             (binding [*sys* (inbound/system (data))]
               (inbound/submit! *sys* {:type :role/add :actor "operator"
                                       :args {:id "clerk" :title "Clerk" :instructions "File things."}})
               (run-test))
             (finally (fs/delete-tree dir)))))))

(defn- msg [role & parts] {:type "message" :message {:message {:role role :parts (vec parts)}}})
(defn- txt [s] {:type "text" :text s})

(defn- write-run! [path entries]
  (fs/create-dirs (fs/parent path))
  (spit (str path) (str/join "\n" (map json/generate-string entries))))

(defn- conversation!
  "A conversation with one finished turn in session `sess`, its session
  file holding the exchange. Returns the wake id."
  [sess exchange]
  (inbound/submit! *sys* {:type :wake/start :actor "operator" :args {:role "clerk" :chat true}})
  (let [wake (:id (core/open-conversation (state) "clerk"))]
    (inbound/submit! *sys* {:type :conversation/turn-start :actor "operator" :args {:wake wake :session sess}})
    (inbound/submit! *sys* {:type :conversation/turn-end :actor core/dispatcher
                            :args {:wake wake :stop-reason "end_turn"}})
    (when exchange
      (write-run! (str (data) "/runs/clerk/conversations-labelled/" sess ".jsonl") exchange))
    wake))

(def grants-exchange
  [(msg "user" (txt "Help me keep track of grant applications."))
   (msg "assistant" (txt "Sure. I will start a list."))])

(defn- calls [] (let [f (str *dir* "/calls")] (if (fs/exists? f) (count (str/split-lines (slurp f))) 0)))

(deftest a-conversation-is-named-from-its-first-exchange-by-one-model-call
  (stand-in! "Tracking grant applications")
  (let [wake (conversation! "sess-1" grants-exchange)
        events (thread-files/name-conversation! *sys* wake)]
    (is (= ["thread/named"] (map :type events)))
    (is (= "Tracking grant applications" (:name (get-in (state) [:wakes wake]))))
    (is (= 1 (calls)))
    (testing "the model was given the exchange, and no tools"
      (let [prompt (slurp (str *dir* "/prompt"))]
        (is (str/includes? prompt "Help me keep track of grant applications."))
        (is (str/includes? prompt "Sure. I will start a list."))))
    (testing "the name is the log's, and the client is sent it ready to show"
      (let [t (first (filter #(= wake (:id %)) (threads/threads (state) (.plusSeconds (java.time.Instant/now) 1))))]
        (is (= "Tracking grant applications" (get (threads/wire-thread t) "name")))))
    (testing "once: asking again calls the model no more"
      (is (nil? (thread-files/name-conversation! *sys* wake)))
      (is (= 1 (calls))))))

(deftest a-conversation-with-no-reply-yet-is-not-named
  (stand-in! "Whatever")
  (let [wake (conversation! "sess-2" [(msg "user" (txt "Hello"))])]
    (is (nil? (thread-files/name-conversation! *sys* wake)))
    (is (zero? (calls)) "no model call without a first exchange")
    (is (nil? (:name (get-in (state) [:wakes wake]))))))

(deftest a-model-that-says-nothing-names-nothing
  (stand-in! "")
  (let [wake (conversation! "sess-3" grants-exchange)]
    (is (nil? (thread-files/name-conversation! *sys* wake)))
    (is (nil? (:name (get-in (state) [:wakes wake]))))))

(deftest a-title-with-hidden-characters-is-cleaned-before-it-is-kept
  (stand-in! "Grants \u202eevil\u200b plan")
  (let [wake (conversation! "sess-4" grants-exchange)]
    (thread-files/name-conversation! *sys* wake)
    (let [t (first (filter #(= wake (:id %)) (threads/threads (state) (java.time.Instant/now))))]
      (is (= "Grants evil plan" (:name (get-in (state) [:wakes wake])))
          "the log never holds a hidden character of a model's title")
      (is (= "Grants evil plan" (get (threads/wire-thread t) "name"))))))

(deftest only-a-conversation-is-named
  (stand-in! "Nope")
  (inbound/submit! *sys* {:type :memo/send :actor "operator" :args {:to "clerk" :subject "a" :body "b"}})
  (inbound/submit! *sys* {:type :wake/start :actor core/dispatcher :args {:role "clerk" :dispatched true}})
  (let [wake (:id (core/working-wake (state) "clerk"))]
    (is (nil? (thread-files/name-conversation! *sys* wake)))
    (is (zero? (calls)))))

;; --- cost and labels of a naming call

(defn- stand-in-with-cost!
  "A model that gives this title and reports this cost."
  [title cost]
  (script! (str *dir* "/harness")
           (str "cat > /dev/null\n"
                "printf '{\"cost_usd\": " cost "}' > report.json\n"
                "printf '%s\\n' '" title "'")))

(defn- week-spend []
  (relay.spend/this-week (core/spend-rows (state)) (java.time.ZoneId/of "UTC") (java.time.Instant/now)))

(deftest what-a-naming-call-cost-is-counted-in-the-weeks-spend
  (stand-in-with-cost! "Tracking grants" "0.5")
  (let [wake (conversation! "sess-c1" grants-exchange)]
    (thread-files/name-conversation! *sys* wake)
    (is (= 0.5M (:cost-usd (week-spend))))
    (is (= "Tracking grants" (:name (get-in (state) [:wakes wake]))))
    (is (= 0.5M (get-in (week-spend) [:roles "clerk" :cost-usd])) "against the conversation's role")))

(deftest a-naming-call-that-gave-no-title-still-cost-money
  (stand-in-with-cost! "" "0.25")
  (let [wake (conversation! "sess-c2" grants-exchange)]
    (is (nil? (thread-files/name-conversation! *sys* wake)))
    (is (nil? (:name (get-in (state) [:wakes wake]))))
    (is (= 0.25M (:cost-usd (week-spend))))))

(deftest a-name-carries-the-labels-its-conversation-could-hold
  (stand-in! "Grants")
  (let [wake (conversation! "sess-c3" grants-exchange)
        [e] (thread-files/name-conversation! *sys* wake)
        bound (core/session-labels-bound (state) (:config *sys*) "clerk")]
    (is (= "thread/named" (:type e)))
    (is (seq bound))
    (is (= (vec (sort bound)) (vec (sort (:labels e)))))))

;; --- reading

(deftest a-conversations-run-is-read-from-its-session-files
  (let [wake (conversation! "sess-5" (conj grants-exchange
                                           (msg "assistant" {:type "tool_call" :tool_call {:id "c" :name "docs" :input {:q "grants"}}})))
        {:keys [entries problem]} (thread-files/read-thread *sys* (state) (str wake))]
    (is (nil? problem))
    (is (= ["given" "said" "call"] (map #(get % "kind") entries)))))

(deftest a-tasks-run-is-read-from-its-transcript
  (inbound/submit! *sys* {:type :memo/send :actor "operator" :args {:to "clerk" :subject "a" :body "b"}})
  (inbound/submit! *sys* {:type :wake/start :actor core/dispatcher :args {:role "clerk" :dispatched true}})
  (let [wake (:id (core/working-wake (state) "clerk"))]
    (write-run! (str (data) "/runs/clerk/" wake "/transcript.jsonl")
                [(msg "user" (txt "Memo a: b")) (msg "assistant" (txt "Done."))])
    (is (= [{"kind" "given" "text" "Memo a: b"} {"kind" "said" "text" "Done."}]
           (:entries (thread-files/read-thread *sys* (state) (str wake)))))))

(deftest a-thread-with-no-files-has-no-entries-and-nothing-else-is-read
  (let [wake (conversation! "sess-6" nil)]
    (is (= [] (:entries (thread-files/read-thread *sys* (state) (str wake))))))
  (testing "an id that names no thread, or no id, reads nothing"
    (doseq [bad ["999" "abc" "../../x" "" nil 7 "1; rm"]]
      (is (:problem (thread-files/read-thread *sys* (state) bad)) (pr-str bad)))))

(deftest a-session-id-that-names-a-path-is-never-read
  ;; A planted file outside the session directory, named by a hostile id.
  (spit (str *dir* "/secret.jsonl") (json/generate-string (msg "user" (txt "SECRET"))))
  (is (= [] (threads/session-ids {:sessions ["../../secret"]}))))

(deftest a-record-too-large-to-hold-is-not-read
  (let [wake (conversation! "sess-7" grants-exchange)
        f (str (data) "/runs/clerk/conversations-labelled/sess-7.jsonl")]
    (with-open [w (java.io.FileWriter. f true)]
      (.write w "\n")
      (dotimes [_ (inc (quot thread-files/max-run-bytes 1024))] (.write w (apply str (repeat 1023 \x))) (.write w "\n")))
    (let [r (thread-files/read-thread *sys* (state) (str wake))]
      (is (nil? (:entries r)))
      (is (str/includes? (:problem r) "too large")))))
