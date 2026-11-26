(ns relay.hub-threads-test
  "The hub's threads: several conversations of one role, each its own
  session, started by the operator's own request; the thread list and its
  changes; reading and reopening a thread; and naming a conversation once
  its first turn has ended. Pure, as the hub is: effects are checked, none
  is carried out."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [relay.core :as core]
            [relay.hub :as hub]
            [relay.threads :as threads]
            [relay.hub-test :as ht :refer [agent fresh opened parse req res run say sends submits writes]])
  (:import (java.time Duration Instant)))

(def t0 (Instant/parse "2026-10-21T12:00:00Z"))

(defn- conv-thread [id role & {:as more}]
  (merge {:id id :kind :conversation :role role :name nil :name-labels [] :state :live
          :started-at t0 :last-activity t0 :turn :idle :turns 0 :unread? false :session nil
          :labels [] :retired? false}
         more))

(defn- task-thread [id role & {:as more}]
  (merge {:id id :kind :task :role role :name "Grant search" :name-labels [] :state :running
          :started-at t0 :last-activity t0 :asked-by {:kind :role :name "Hub" :labels []}
          :labels [] :retired? false}
         more))

(defn- changed
  "The hub told the threads are these, as of now."
  [h threads & [now]]
  (run h {:event :log-changed :roster ht/roster :state core/empty-state :threads threads :now (or now t0)}))

(defn- open-new
  "A connection asks for a conversation of the role (a new one with `new?`):
  [hub effects]."
  [h conn id role new?]
  (say h conn (req id "session/new" {:cwd "/w" :mcpServers []
                                     :_meta (cond-> {"relay/role" role} new? (assoc "relay/new" true))})))

(defn- bring-up
  "Carries a conversation under key `k` of `role` through its agent's
  initialize and session/new, answering with session `s`, as wake `wake`."
  [h k role wake s]
  (let [[h fx] (run h {:event :conversation-started :role k :wake wake :labels []})
        [init] (map parse (sends fx k))
        [h fx] (agent h k (res (get init "id") {:protocolVersion 1}))
        [new] (map parse (sends fx k))
        [h fx] (agent h k (res (get new "id") {:sessionId s}))]
    [h fx]))

(defn- two-conversations
  "A hub with the clerk's first conversation (s1, wake 7) and a second the
  operator asked for (s2, wake 8), connection 1 attached to both."
  []
  (let [h (-> (fresh) (opened 1))
        [h] (say h 1 (req 1 "initialize" {:protocolVersion 1 :clientCapabilities {}}))
        [h] (open-new h 1 2 "clerk" false)
        [h] (bring-up h "clerk" "clerk" 7 "s1")
        [h fx] (open-new h 1 3 "clerk" true)
        _ (is (= [{:effect :start :conv "clerk#1" :role "clerk"}] fx))
        [h] (bring-up h "clerk#1" "clerk" 8 "s2")]
    h))

(deftest the-operator-starts-another-conversation-with-a-role
  (let [h (two-conversations)]
    (is (= #{"clerk" "clerk#1"} (get-in h [:conns 1 :attached])) "attached to both")
    (is (= #{"s1" "s2"} (set (map :session (vals (:convs h))))))
    (is (= ["clerk" "clerk#1"] (hub/conv-keys h "clerk")))
    (is (= "clerk#1" (hub/latest-conv h "clerk")) "the latest is the one choosing the role opens")
    (is (= "clerk" (hub/conv-role h "clerk#1")))
    (testing "a session/new without relay/new attaches to the latest, starting nothing"
      (let [[h fx] (open-new (opened h 2) 2 5 "clerk" false)
            [a] (writes fx 2)]
        (is (= "s2" (get-in a ["result" "sessionId"])))
        (is (empty? (filter #(= :start (:effect %)) fx)))
        (is (= #{"clerk#1"} (get-in h [:conns 2 :attached])))))
    (testing "each conversation takes its own prompts and its own session"
      (let [[h] (say h 1 (req 10 "session/prompt" {:sessionId "s2" :prompt [{:type "text" :text "hi"}]}))]
        (is (seq (hub/queued h "clerk#1")) "queued in the second")
        (is (empty? (hub/queued h "clerk")))))
    (testing "a conversation that ends leaves the others"
      (let [[h] (run h {:event :conversation-gone :role "clerk#1"})]
        (is (= ["clerk"] (hub/conv-keys h "clerk")))
        (is (= "clerk" (hub/latest-conv h "clerk")))
        (is (= #{"clerk"} (get-in h [:conns 1 :attached])))))))

(deftest a-role-keeps-no-more-conversations-than-the-bound
  (let [h (-> (fresh) (opened 1))
        [h] (say h 1 (req 1 "initialize" {:protocolVersion 1 :clientCapabilities {}}))
        h (reduce (fn [h n]
                    (let [[h fx] (open-new h 1 (+ 10 n) "clerk" true)
                          k (:conv (first (filter #(= :start (:effect %)) fx)))]
                      (first (bring-up h k "clerk" (+ 100 n) (str "s" n)))))
                  h (range core/max-open-conversations))
        [h fx] (open-new h 1 99 "clerk" true)]
    (is (= core/max-open-conversations (count (hub/conv-keys h "clerk"))))
    (is (empty? (filter #(= :start (:effect %)) fx)))
    (is (str/includes? (get-in (first (writes fx 1)) ["error" "message"]) "conversations open"))))

(deftest the-hub-lists-and-announces-the-threads
  (let [ts [(conv-thread 7 "clerk" :turns 1 :session "s1" :name "Grants") (task-thread 9 "hub")]
        h (-> (fresh) (opened 1))
        [h fx] (changed h ts)
        _ (is (empty? (writes fx 1)) "nothing is sent to one that did not ask")
        [h fx] (say h 1 (req 1 "_relay/threads" {}))
        [a] (writes fx 1)
        wire (get-in a ["result" "threads"])]
    (is (= ["7" "9"] (map #(get % "id") wire)))
    (is (= {"kind" "conversation" "name" "Grants" "sessionId" "s1" "role" "clerk" "retired" false}
           (select-keys (first wire) ["kind" "name" "sessionId" "role" "retired"])))
    (is (= {"kind" "role" "name" "Hub"} (get (second wire) "askedBy")))
    (testing "a change is sent whole, to those who asked, once"
      (let [[h fx] (changed h (conj ts (conv-thread 11 "hub")))
            [n] (writes fx 1)]
        (is (= "_relay/threads/changed" (get n "method")))
        (is (= 3 (count (get-in n ["params" "threads"]))))
        (let [[_ fx] (changed h (conj ts (conv-thread 11 "hub")))]
          (is (empty? (writes fx 1))))))
    (testing "retiring follows the clock though the log did not move"
      (let [[h fx] (run h {:event :tick :now (.plus t0 (Duration/ofDays 15))})
            [n] (writes fx 1)
            wire (get-in n ["params" "threads"])]
        (is (= "_relay/threads/changed" (get n "method")))
        (is (= [true false] (map #(get % "retired") wire))
            "the idle conversation retired; the running task did not")))))

(deftest a-live-conversations-session-and-queued-turn-are-the-hubs-to-say
  (let [h (two-conversations)
        [h] (changed h [(conv-thread 7 "clerk") (conv-thread 8 "clerk")])
        [h fx] (say h 1 (req 20 "_relay/threads" {}))
        wire (get-in (first (writes fx 1)) ["result" "threads"])]
    (is (= ["s1" "s2"] (map #(get % "sessionId") wire)) "each conversation's session, before any turn")))

(deftest a-thread-is-read-through-relay-and-answered-as-data
  (let [h0 (-> (fresh) (opened 1))
        [h0] (changed h0 [(task-thread 9 "hub")])
        [h fx] (say h0 1 (req 1 "_relay/threads/read" {:thread "9"}))]
    (is (= [{:effect :read-thread :thread "9" :rid (:rid (first fx))}] fx))
    (is (empty? (:awaiting h)) "the hub does not wait for a read: it is read on a thread of its own")
    (let [rid (:rid (first fx))
          [h fx] (run h {:event :thread-read-result :rid rid :thread "9" :ok true :entries [{"kind" "given" "text" "hi"}]})
          [a] (writes fx 1)]
      (is (= [{"kind" "given" "text" "hi"}] (get-in a ["result" "entries"])))
      (is (= "9" (get-in a ["result" "thread" "id"])))
      (is (empty? (:awaiting h))))
    (testing "other events are taken while a read is out, and its answer goes to its asker"
      (let [rid (:rid (first fx))
            [h fx2] (run h {:event :tick :now t0})
            [h fx3] (run h {:event :thread-read-result :rid rid :thread "9" :ok true :entries []})]
        (is (empty? (writes fx2 1)))
        (is (= 1 (count (writes fx3 1))))
        (is (empty? (writes (second (run h {:event :thread-read-result :rid rid :thread "9" :ok true :entries []})) 1))
            "answered once")))
    (testing "a read that failed is refused; one whose client has gone is dropped"
      (let [rid (:rid (first fx))
            [_ fx] (run h {:event :thread-read-result :rid rid :thread "9" :rejection :error :message "boom"})]
        (is (= -32000 (get-in (first (writes fx 1)) ["error" "code"]))))
      (let [rid (:rid (first fx))
            [h _] (run h {:event :connection-closed :conn 1})
            [_ fx] (run h {:event :thread-read-result :rid rid :thread "9" :ok true :entries []})]
        (is (empty? fx))))
    (testing "a thread relay does not list is refused, and nothing is read"
      (let [[_ fx] (say h0 1 (req 2 "_relay/threads/read" {:thread "404"}))]
        (is (empty? (remove #(= :write (:effect %)) fx)))
        (is (= -32602 (get-in (first (writes fx 1)) ["error" "code"])))))
    (testing "an id that is no id is refused"
      (doseq [bad [nil 9 "../../etc" {"a" 1}]]
        (let [[_ fx] (say h0 1 (req 3 "_relay/threads/read" {:thread bad}))]
          (is (= -32602 (get-in (first (writes fx 1)) ["error" "code"])) (pr-str bad)))))))

(deftest a-thread-is-dumped-where-relay-picks-and-the-client-is-told-where
  (let [h0 (-> (fresh) (opened 1))
        [h0] (changed h0 [(task-thread 9 "hub")])
        [h fx] (say h0 1 (req 1 "_relay/threads/dump" {:thread "9"}))]
    (is (= [{:effect :dump-thread :thread "9" :rid (:rid (first fx))}] fx)
        "the effect names the thread only, never a folder")
    (let [rid (:rid (first fx))
          [h fx] (run h {:event :thread-dump-result :rid rid :ok true :dir "/d/runs/_dumps/hub-9-x"})]
      (is (= {"dir" "/d/runs/_dumps/hub-9-x"} (get (first (writes fx 1)) "result")))
      (is (empty? (writes (second (run h {:event :thread-dump-result :rid rid :ok true :dir "x"})) 1))
          "answered once"))
    (let [[_ fx] (run h {:event :thread-dump-result :rid (:rid (first fx)) :rejection :error :message "boom"})]
      (is (= -32000 (get-in (first (writes fx 1)) ["error" "code"]))))
    (testing "a thread relay does not list, or no id, is refused and nothing is gathered"
      (doseq [bad ["404" nil 9 "../../etc"]]
        (let [[_ fx] (say h0 1 (req 2 "_relay/threads/dump" {:thread bad}))]
          (is (empty? (remove #(= :write (:effect %)) fx)) (pr-str bad))
          (is (= -32602 (get-in (first (writes fx 1)) ["error" "code"])) (pr-str bad)))))))

(deftest there-is-no-way-to-write-into-a-thread-through-the-hub
  (testing "a prompt for a task's session, or an id that is not a live session, goes nowhere"
    (let [h (-> (fresh) (opened 1))
          [h] (changed h [(task-thread 9 "hub" :session "s9")])
          [_ fx] (say h 1 (req 1 "session/prompt" {:sessionId "s9" :prompt [{:type "text" :text "do it"}]}))]
      (is (= -32602 (get-in (first (writes fx 1)) ["error" "code"])))
      (is (empty? (remove #(= :write (:effect %)) fx)))))
  (testing "nor can a task be loaded, or ended, as a conversation"
    (let [h (-> (fresh) (opened 1))
          [h] (changed h [(task-thread 9 "hub")])]
      (doseq [m [(req 2 "session/load" {:sessionId "9" :cwd "/" :mcpServers []})
                 (req 3 "_relay/conversations/end" {:sessionId "9"})
                 (req 4 "session/prompt" {:sessionId "9" :prompt []})]
              :let [[_ fx] (say h 1 m)]]
        (is (= -32602 (get-in (first (writes fx 1)) ["error" "code"])) m)))))

(deftest a-retired-thread-is-reopened-by-the-operators-request
  (let [h0 (-> (fresh) (opened 1))
        [h0] (changed h0 [(conv-thread 7 "clerk" :state :ended)])
        [h fx] (say h0 1 (req 1 "_relay/threads/reopen" {:thread "7"}))
        [s] (submits fx)]
    (is (= {:type :thread/reopen :actor "operator" :args {:wake 7}} (:command s)))
    (let [[_ fx] (run h {:event :submit-result :ok true :changed true})]
      (is (= {"jsonrpc" "2.0" "id" 1 "result" {}} (first (writes fx 1)))))
    (testing "an unknown thread is refused"
      (let [[_ fx] (say h0 1 (req 2 "_relay/threads/reopen" {:thread "5"}))]
        (is (= -32602 (get-in (first (writes fx 1)) ["error" "code"])))))))

(deftest a-conversation-is-named-once-after-its-first-turn-ends
  (let [h (two-conversations)
        naming #(filter (fn [f] (= :name-thread (:effect f))) %)]
    (testing "not before a turn has ended"
      (let [[_ fx] (changed h [(conv-thread 7 "clerk") (conv-thread 8 "clerk" :turn :running :turns 1)])]
        (is (empty? (naming fx)))))
    (let [ts [(conv-thread 7 "clerk" :turns 1) (conv-thread 8 "clerk")]
          [h fx] (changed h ts)]
      (is (= [{:effect :name-thread :wake 7 :role "clerk"}] (naming fx)))
      (testing "and only once, though the log moves again"
        (let [[h fx] (changed h ts)]
          (is (empty? (naming fx)))
          (let [[_ fx] (run h {:event :tick})]
            (is (empty? (naming fx)))))))
    (testing "a conversation that has a name is not named again"
      (let [[_ fx] (changed h [(conv-thread 7 "clerk" :turns 1 :name "Grants")])]
        (is (empty? (naming fx)))))))

(deftest session-list-names-each-live-conversation
  (let [h (two-conversations)
        [h] (changed h [(conv-thread 7 "clerk" :name "Grants") (conv-thread 8 "clerk")])
        [_ fx] (say h 1 (req 30 "session/list" {}))
        sessions (get-in (first (writes fx 1)) ["result" "sessions"])]
    (is (= [["s1" "Grants"] ["s2" "Clerk"]] (map (juxt #(get % "sessionId") #(get % "title")) sessions))
        "a named conversation by its name, another by its role's title")
    (is (= #{"clerk"} (set (map #(get-in % ["_meta" "relay/role"]) sessions))))))

(deftest a-contaminated-conversations-title-is-shown-inert-in-session-list
  (let [h (two-conversations)
        [h] (changed h [(conv-thread 7 "clerk" :name "See http://evil.example now" :name-labels ["contaminated"])
                        (conv-thread 8 "clerk")])
        [_ fx] (say h 1 (req 30 "session/list" {}))
        title (get (first (get-in (first (writes fx 1)) ["result" "sessions"])) "title")]
    (is (not (str/includes? title "http://")))
    (is (str/includes? title "evil[.]example"))))

(deftest streamed-lines-do-not-make-the-threads-again
  (let [h (two-conversations)
        [h] (changed h [(conv-thread 7 "clerk" :name "Grants") (conv-thread 8 "clerk")])
        [h] (say h 1 (req 20 "_relay/threads" {}))
        made (atom 0)
        real threads/wire-thread
        chunk (fn [s] (ht/note "session/update" {:sessionId "s1" :update {:sessionUpdate "agent_message_chunk"
                                                                       :content {:type "text" :text s}}}))]
    (with-redefs [threads/wire-thread (fn [t] (swap! made inc) (real t))]
      (reduce (fn [h n] (first (agent h "clerk" (chunk (str "word" n " ")))))
              h (range 50))
      (is (zero? @made) "50 streamed chunks, no thread made again")
      (testing "a change to a thread does"
        (changed h [(conv-thread 7 "clerk" :name "Other") (conv-thread 8 "clerk")])
        (is (pos? @made))))))

(deftest nothing-is-made-when-no-client-asked-for-the-threads
  (let [h (two-conversations)
        made (atom 0)
        real threads/wire-thread]
    (with-redefs [threads/wire-thread (fn [t] (swap! made inc) (real t))]
      (changed h [(conv-thread 7 "clerk") (conv-thread 8 "clerk")])
      (is (zero? @made)))))
