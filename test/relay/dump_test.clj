(ns relay.dump-test
  "relay dump: a thread's whole record, raw, in a folder relay picks under
  runs/_dumps, over a staged data directory with a wake and a
  conversation."
  (:require [babashka.fs :as fs]
            [cheshire.core :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [relay.cli :as cli]
            [relay.core :as core]
            [relay.dump :as dump]
            [relay.inbound :as inbound]
            [relay.scenario-runner :as runner]
            [relay.test-support :as support])
  (:import (java.time Instant)))

(deftest the-events-about-a-thread-are-its-start-and-those-naming-it
  (let [events [{:seq 1 :type "wake/started" :data {:role "a"}}
                {:seq 2 :type "memo/closed" :data {:wake 1}}
                {:seq 3 :type "wake/started" :data {:role "b"}}
                {:seq 4 :type "wake/ended" :data {:wake 3}}
                {:seq 5 :type "wake/ended" :data {:wake 1}}]]
    (is (= [1 2 5] (map :seq (dump/thread-events events 1))))
    (is (= [3 4] (map :seq (dump/thread-events events 3))))
    (is (= [] (dump/thread-events events 9)))))

(deftest a-dump-is-named-for-its-role-thread-and-time
  (is (= "steward-12-20261126T093005Z"
         (dump/dump-name {:role "steward" :id 12} (Instant/parse "2026-11-26T09:30:05.123Z")))))

(defn- files-under [dir]
  (set (for [f (fs/glob dir "**") :when (fs/regular-file? f)] (str (fs/relativize dir f)))))

(deftest a-wake-and-a-conversation-are-dumped-whole-and-raw
  (let [file (first (filter #(= "operator-memo-closed" (runner/scenario-name %)) (runner/scenario-files)))
        result (runner/run-scenario! file {:keep? true})
        dir (:dir result)]
    (try
      (is (:pass? result) (pr-str (:failures result)))
      (let [sys (inbound/system dir)
            wake (first (filter #(= "steward" (:role %)) (vals (:wakes (inbound/current-state sys)))))
            started (inbound/submit! sys {:type :wake/start :actor core/operator
                                          :args {:role "steward" :chat true :note "talk"}})
            chat (:seq (first (filter #(= "wake/started" (:type %)) started)))
            _ (inbound/submit! sys {:type :wake/end :actor core/dispatcher
                                    :args {:wake chat :outcome "ran" :said "Conversation ended."
                                           :sessions ["conv-1"]}})
            _ (fs/create-dirs (fs/path dir "runs/steward/conversations-labelled"))
            transcript (fs/path dir "runs/steward" (str (:id wake)) "transcript.jsonl")
            _ (fs/copy transcript (fs/path dir "runs/steward/conversations-labelled/conv-1.jsonl"))
            opts {:agentloop support/agentloop-bin}]
        (testing "a wake: its run folder, its log events, its row, and an index"
          (let [{out :dir} (dump/dump! sys (str (:id wake)) opts)
                files (files-under out)]
            (is (= (str (fs/path dir "runs" "_dumps")) (str (fs/parent out))))
            (is (str/starts-with? (str (fs/file-name out)) (str "steward-" (:id wake) "-")))
            (is (contains? files "run/transcript.jsonl"))
            (is (= (slurp (str transcript)) (slurp (str (fs/path out "run/transcript.jsonl"))))
                "the transcript is copied as it is, content and all")
            (is (contains? files "index.md"))
            (let [events (map #(json/parse-string % true) (str/split-lines (slurp (str (fs/path out "log.jsonl")))))]
              (is (= (:id wake) (:seq (first events))))
              (is (every? #(or (= (:id wake) (:seq %)) (= (:id wake) (get-in % [:data :wake]))) events))
              (is (some #(= "wake/ended" (:type %)) events)))
            (is (= "steward" (:role (json/parse-string (slurp (str (fs/path out "row.json"))) true))))
            (if support/agentloop-bin
              (is (contains? files "traces.otlp.jsonl"))
              (println "SKIP: agentloop is not built, so no trace."))))
        (testing "two dumps at the same moment get a folder each"
          (let [sys (assoc sys :clock (constantly (Instant/parse "2026-11-26T09:30:05Z")))
                a (:dir (dump/dump! sys (str (:id wake)) opts))
                b (:dir (dump/dump! sys (str (:id wake)) opts))]
            (is (not= a b))
            (is (str/ends-with? b "-2"))))
        (testing "a conversation: each session's file"
          (let [{out :dir} (dump/dump! sys (str chat) opts)]
            (is (= (slurp (str transcript)) (slurp (str (fs/path out "sessions/conv-1.jsonl")))))
            (is (str/includes? (slurp (str (fs/path out "index.md"))) "conversation"))))
        (testing "the command says where it went, and refuses what is no thread"
          (let [{:keys [exit out]} (cli/execute ["--data" dir "dump" (str (:id wake))])]
            (is (= 0 exit))
            (is (str/starts-with? (first out) (str "Wrote " (fs/path dir "runs" "_dumps")))))
          (doseq [bad ["999999" "../x" "1 2"]]
            (is (:problem (dump/dump! sys bad)) bad))))
      (finally (fs/delete-tree dir)))))
