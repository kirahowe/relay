(ns relay.walk-runner-test
  (:require [cheshire.core :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [relay.thread-files :as thread-files]
            [relay.walk-runner :as wr]))

(defn- role-request [role content]
  {:system [{:type "text" :text (str "You are a role. Your id is `" role "`.")}]
   :messages [{:role "user" :content "earlier"}
              {:role "assistant" :content [{:type "text" :text "ok"}]}
              {:role "user" :content content}]})

(defspec a-log-line-holds-the-last-user-text-as-one-json-string 200
  (prop/for-all [text gen/string]
    (let [line (wr/log-line (role-request "steward" text))]
      (and (str/starts-with? line "steward \"")
           (str/ends-with? line "\n")
           (= 1 (count (filter #{\newline} line)))
           (= text (json/parse-string (subs line (count "steward ") (dec (count line)))))))))

(deftest the-last-user-text-is-its-text-blocks
  (is (= "a\nb" (wr/last-user-text (role-request "x" [{:type "text" :text "a"}
                                                         {:type "tool_result" :tool_use_id "t" :content "no"}
                                                         {:type "text" :text "b"}]))))
  (is (= "plain" (wr/last-user-text (role-request "x" "plain"))))
  (is (= "" (wr/last-user-text {:messages []}))))

(deftest a-request-is-logged-under-whom-it-is-for
  (is (= "steward" (wr/requester (role-request "steward" "hi"))))
  (is (= "naming" (wr/requester {:system thread-files/naming-instructions
                                 :messages [{:role "user" :content "The operator wrote: ..."}]})))
  (is (= "other" (wr/requester {:system "something else" :messages []}))))

(deftest the-arguments-parse-or-say-what-is-wrong
  (let [o (wr/parse-args [] "/w/relay")]
    (is (= {:relay-tui-dir "/w/relay-tui" :agentloop-dir "/w/agentloop" :factory-dir "/w/factory"
            :budget-s nil :files nil}
           o)))
  (let [o (wr/parse-args ["--relay-tui-dir" "/x/tui" "--budget-s" "120" "walks/a.edn" "walks/b.edn"] "/w/relay")]
    (is (= "/x/tui" (:relay-tui-dir o)))
    (is (= 120 (:budget-s o)))
    (is (= ["walks/a.edn" "walks/b.edn"] (:files o))))
  (testing "a relative directory is made absolute"
    (is (str/ends-with? (:factory-dir (wr/parse-args ["--factory-dir" "f"] "/w/relay")) "/f")))
  (is (:error (wr/parse-args ["--budget-s"] "/w/relay")))
  (is (:error (wr/parse-args ["--budget-s" "soon"] "/w/relay")))
  (is (:error (wr/parse-args ["--budget-s" "0"] "/w/relay")))
  (is (:error (wr/parse-args ["--frobnicate"] "/w/relay"))))

(deftest what-is-left-running-is-what-names-the-walks-directories
  (let [ps (str "  101 /bin/zsh\n"
                "  202 bb relay acp --data /tmp/relay-walk-1/data\n"
                "  303 /tmp/walk-x/bin/relay-tui --state-dir /tmp/walk-x/state\n"
                "  404 bb walk /tmp/relay-walk-1\n")]
    (is (= ["202 bb relay acp --data /tmp/relay-walk-1/data"
            "303 /tmp/walk-x/bin/relay-tui --state-dir /tmp/walk-x/state"]
           (wr/survivors ps ["/tmp/relay-walk-1" "/tmp/walk-x"] 404)))
    (is (= [] (wr/survivors ps ["/tmp/elsewhere"] 404)))))
