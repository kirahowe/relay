(ns relay.serve-threads-test
  "Threads through relay serve, end to end over its socket: several
  conversations of one role, each its own agent and session, the thread
  list a client is sent and kept up to date, a task from a memo listed
  read-only, reading one, and reopening one. A fake agent whose session id
  is its own (relay.serve-support)."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [relay.acp-client :as client]
            [relay.core :as core]
            [relay.inbound :as inbound]
            [relay.serve-support :refer [agent-script *dir* *sys* data state events wait-for with-service connect! new-session! done!]]))

(def agent-with-its-own-sessions
  "The fake agent, each of whose sessions is named for its process."
  (str/replace agent-script "s1" "s$$"))

(defn- threads [c]
  (get-in (client/request! c "_relay/threads" {}) ["result" "threads"]))

(deftest a-role-keeps-several-conversations-each-its-own-session
  (with-service
    (fn [_]
      (let [a (connect! :role "clerk")]
        (try
          (let [s-a (get-in (new-session! a "clerk") ["result" "sessionId"])
                s-b (get-in (client/request! a "session/new" {:cwd *dir* :mcpServers []
                                                              :_meta {"relay/role" "clerk" "relay/new" true}})
                            ["result" "sessionId"])]
            (is (and (string? s-a) (string? s-b) (not= s-a s-b)) "a second conversation has a session of its own")
            (is (= 2 (count (filter :chat (vals (:wakes (state)))))) "each is a wake")
            (testing "the thread list has both, latest first, and says which is which"
              (is (wait-for #(= 2 (count (threads a)))))
              (let [ts (threads a)]
                (is (= [s-b s-a] (map #(get % "sessionId") ts)))
                (is (every? #(= "conversation" (get % "kind")) ts))
                (is (every? #(= "clerk" (get % "role")) ts))))
            (testing "choosing the role again opens its latest, starting nothing"
              (let [c (connect!)]
                (try (client/request! c "initialize" {:protocolVersion 1})
                     (is (= s-b (get-in (client/request! c "session/new" {:cwd *dir* :mcpServers [] :_meta {"relay/role" "clerk"}})
                                        ["result" "sessionId"])))
                     (is (= 2 (count (filter :chat (vals (:wakes (state)))))))
                     (finally (done! c)))))
            (testing "each takes its own prompts"
              (is (= "end_turn" (get-in (client/request! a "session/prompt"
                                                         {:sessionId s-a :prompt [{:type "text" :text "Hello"}]})
                                        ["result" "stopReason"])))
              (is (wait-for #(= [1 0] (map (fn [t] (get t "turns")) (sort-by (fn [t] (not= s-a (get t "sessionId"))) (threads a)))))))
            (testing "one turn at a time per role: the second conversation's turn waits for the first's"
              (let [id (client/request-async! a "session/prompt" {:sessionId s-a :prompt [{:type "text" :text "SLOW one"}]})]
                (Thread/sleep 300)
                (let [r (client/request! a "session/prompt" {:sessionId s-b :prompt [{:type "text" :text "second"}]})]
                  (is (= "end_turn" (get-in r ["result" "stopReason"])) (pr-str r)))
                (is (= "end_turn" (get-in (client/response a id 10000) ["result" "stopReason"]))))))
          (finally (done! a)))))
    agent-with-its-own-sessions))

(deftest a-task-from-a-memo-is-listed-read-only-and-can-be-read-and-reopened
  (with-service
    (fn [_]
      (let [a (connect! :role "clerk")]
        (try
          (client/request! a "initialize" {:protocolVersion 1})
          (inbound/submit! *sys* {:type :memo/send :actor core/operator
                                  :args {:to "clerk" :subject "Grant search" :body "Find grants."}})
          (inbound/submit! *sys* {:type :wake/start :actor core/dispatcher :args {:role "clerk" :dispatched true}})
          (let [wake (:id (core/working-wake (state) "clerk"))
                task (fn [] (first (filter #(= "task" (get % "kind")) (threads a))))]
            (is (wait-for task))
            (is (= {"name" "Grant search" "state" "running" "role" "clerk" "id" (str wake)
                    "askedBy" {"kind" "operator" "name" nil}}
                   (select-keys (task) ["name" "state" "role" "id" "askedBy"])))
            (is (not (contains? (task) "sessionId")) "nothing to talk to: a task has no session")
            (testing "it ends, and the list changes"
              (inbound/submit! *sys* {:type :wake/end :actor core/dispatcher
                                      :args {:wake wake :outcome "ran" :exit 0 :said "done"}})
              (is (wait-for #(= "done" (get (task) "state")))))
            (testing "nothing can be sent into it"
              (doseq [m [["session/prompt" {:sessionId (str wake) :prompt [{:type "text" :text "hi"}]}]
                         ["session/load" {:sessionId (str wake) :cwd *dir* :mcpServers []}]]]
                (is (get (client/request! a (first m) (second m)) "error") (pr-str m))))
            (testing "reading it gives entries, and an id that is no thread is refused"
              (is (= [] (get-in (client/request! a "_relay/threads/read" {:thread (str wake)}) ["result" "entries"])))
              (is (get (client/request! a "_relay/threads/read" {:thread "9999"}) "error")))
            (testing "dumping it writes a folder under runs/_dumps and says where"
              (let [d (get-in (client/request! a "_relay/threads/dump" {:thread (str wake)}) ["result" "dir"])]
                (is (str/starts-with? (str d) (str (fs/path (:data-dir *sys*) "runs" "_dumps"))) (pr-str d))
                (is (fs/regular-file? (fs/path d "log.jsonl"))))
              (is (get (client/request! a "_relay/threads/dump" {:thread "9999"}) "error")))
            (testing "reopening is recorded, and nothing else changes"
              (is (= {} (get (client/request! a "_relay/threads/reopen" {:thread (str wake)}) "result")))
              (is (some #(= "thread/reopened" (:type %)) (events)))
              (is (= 1 (count (filter #(= "task" (get % "kind")) (threads a)))))))
          (finally (done! a)))))))
