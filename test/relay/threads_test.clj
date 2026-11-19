(ns relay.threads-test
  "Threads: conversations and tasks listed per role from the state, their
  names, who asked, retiring (a pure function of the log and the clock,
  never a deletion), the wire form, and what a client is sent when it reads
  one. Examples first, then properties over states made by core-test's
  model of relay."
  (:require [cheshire.core :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [relay.core :as core]
            [relay.core-test :as ct]
            [relay.spend]
            [relay.text :as text]
            [relay.threads :as threads])
  (:import (java.time Duration Instant)))

(defn- seeded []
  (-> (ct/world)
      (ct/run "operator" :role/add {:id "hub" :title "Steward" :instructions "c"})
      (ct/run "operator" :role/add {:id "scout" :title "Scout" :instructions "c"})))

(defn- open-chat [w role] (ct/run w "operator" :wake/start {:role role :chat true}))
(defn- chat-id [w role] (:id (core/open-conversation (:state w) role)))

(defn- one-turn [w role]
  (let [chat (chat-id w role)]
    (-> w (ct/run "operator" :conversation/turn-start {:wake chat :session (str "sess-" chat)})
        (ct/advance 5)
        (ct/run "dispatcher" :conversation/turn-end {:wake chat :stop-reason "end_turn"}))))

(defn- threads-of [w role]
  (filterv #(= role (:role %)) (threads/threads (:state w) (:now w))))

(deftest a-role-has-many-conversations-each-its-own-wake
  (let [w (-> (seeded) (open-chat "hub") (one-turn "hub") (ct/advance 60) (open-chat "hub") (ct/advance 60) (open-chat "hub"))
        ts (threads-of w "hub")]
    (is (= 3 (count ts)))
    (is (every? #(= :conversation (:kind %)) ts))
    (is (= 3 (count (distinct (map :id ts)))))
    (testing "latest first, and choosing the role opens the latest"
      (is (= (sort > (map :id ts)) (map :id ts)))
      (is (= (:id (first ts)) (chat-id w "hub"))))
    (testing "each has its own turns"
      (is (= [0 0 1] (map :turns ts))))))

(deftest a-task-says-who-asked-and-starts-from-the-memos-subject
  (let [w (-> (seeded)
              (ct/run "hub" :memo/send {:to "scout" :subject "Grant search" :body "Find grants."})
              (ct/run "dispatcher" :wake/start {:role "scout" :dispatched true}))
        [t :as ts] (threads-of w "scout")]
    (is (= 1 (count ts)))
    (is (= :task (:kind t)))
    (is (= "Grant search" (:name t)))
    (is (= {:kind :role :name "Steward"} (select-keys (:asked-by t) [:kind :name])))
    (is (= :running (:state t)))
    (testing "done once the wake ends"
      (let [w (ct/run w "dispatcher" :wake/end {:wake (:id t) :outcome "ran" :exit 0 :said "ok"})
            [t] (threads-of w "scout")]
        (is (= :done (:state t)))
        (is (= (:now w) (:last-activity t)))))
    (testing "the wire form for a client"
      (is (= {"kind" "task" "role" "scout" "name" "Grant search" "state" "running"
              "askedBy" {"kind" "role" "name" "Steward"} "retired" false}
             (select-keys (threads/wire-thread t) ["kind" "role" "name" "state" "askedBy" "retired"]))))))

(deftest a-routines-task-starts-from-the-routines-name
  (let [w (-> (seeded)
              (ct/run "scout" :routine/write {:name "morning-sweep" :schedule "every 10m" :instructions "Look."}))
        w (ct/advance w 600)
        w (ct/run w "dispatcher" :tick {})
        w (ct/run w "dispatcher" :wake/start {:role "scout" :dispatched true})
        [t] (threads-of w "scout")]
    (is (= :task (:kind t)))
    (is (= "morning-sweep" (:name t)))
    (is (= :routine (:kind (:asked-by t))))
    (is (= "morning-sweep" (:name (:asked-by t))))))

(deftest a-memo-from-the-operator-is-asked-by-the-operator
  (let [w (-> (seeded)
              (ct/run "operator" :memo/send {:to "hub" :subject "Plan the week" :body "b"})
              (ct/run "dispatcher" :wake/start {:role "hub" :dispatched true}))
        [t] (threads-of w "hub")]
    (is (= :operator (:kind (:asked-by t))))
    (is (= {"kind" "operator" "name" nil} (threads/wire-asked-by (:asked-by t))))))

;; --- retiring

(def t0 ct/t0)

(defn- thread-at [last-activity & {:as more}]
  (merge {:kind :conversation :state :live :turn :idle :last-activity last-activity} more))

(deftest a-thread-retires-after-fourteen-days-without-a-turn
  (let [at (Instant/parse "2026-10-01T00:00:00Z")
        t (thread-at at)]
    (is (false? (threads/retired? t (.plus at (Duration/ofDays 13)))))
    (is (false? (threads/retired? t (.minusSeconds (.plus at (Duration/ofDays 14)) 1))))
    (is (true? (threads/retired? t (.plus at (Duration/ofDays 14)))))
    (is (true? (threads/retired? t (.plus at (Duration/ofDays 400)))))
    (testing "never while something runs"
      (is (false? (threads/retired? (thread-at at :turn :running) (.plus at (Duration/ofDays 40)))))
      (is (false? (threads/retired? (thread-at at :state :running :kind :task) (.plus at (Duration/ofDays 40))))))))

(deftest retiring-keeps-the-thread-and-reopening-brings-it-back
  (let [w (-> (seeded) (open-chat "hub") (one-turn "hub"))
        chat (chat-id w "hub")
        w (ct/run w "dispatcher" :wake/end {:wake chat :outcome "ran" :exit 0 :said "bye"})
        late (assoc w :now (.plus ^Instant (:now w) (Duration/ofDays 15)))
        [t] (threads-of late "hub")]
    (is (false? (:retired? (first (threads-of w "hub")))))
    (is (true? (:retired? t)) "retired after 15 days")
    (is (= chat (:id t)) "still listed: nothing was deleted")
    (testing "reopening is the operator's, and counts from then"
      (is (= :forbidden (:rejected (ct/run late "dispatcher" :thread/reopen {:wake chat}))))
      (is (= :not-found (:rejected (ct/run late "operator" :thread/reopen {:wake 9999}))))
      (let [back (ct/run late "operator" :thread/reopen {:wake chat})
            [t] (threads-of back "hub")]
        (is (nil? (:rejected back)))
        (is (false? (:retired? t)))
        (is (= (:now late) (:last-activity t)))
        (is (true? (:retired? (first (threads-of (assoc back :now (.plus ^Instant (:now back) (Duration/ofDays 14))) "hub")))))))))

;; --- names

(deftest a-conversation-is-named-once-from-its-first-exchange
  (let [w (-> (seeded) (open-chat "hub") (one-turn "hub"))
        chat (chat-id w "hub")
        named #(ct/run %1 "dispatcher" :thread/name (merge {:wake chat} %2))]
    (testing "only the dispatcher names one, and only a conversation"
      (is (= :forbidden (:rejected (ct/run w "operator" :thread/name {:wake chat :name "x"}))))
      (is (= :not-found (:rejected (named (ct/run w "hub" :memo/send {:to "scout" :subject "a" :body "b"}) {:wake 9999 :name "x"})))))
    (testing "a name is cleaned to one short line"
      (let [w1 (named w {:name "  \"Planning the grants and more\"\n\n."})]
        (is (= "Planning the grants and more" (:name (first (threads-of w1 "hub")))))
        (is (= [] (:last (named w1 {:name "A second name"}))) "named once")
        (is (= "Planning the grants and more" (:name (first (threads-of (named w1 {:name "Other"}) "hub")))))))
    (testing "nothing to say is refused"
      (is (= :invalid (:rejected (named w {:name " \"\" "}))))
      (is (= :invalid (:rejected (named w {:name "​​"})))))
    (testing "a long one is cut at a word"
      (let [n (:name (first (threads-of (named w {:name (str/join " " (repeat 40 "word"))}) "hub")))]
        (is (<= (count n) (inc core/max-thread-name)))
        (is (str/ends-with? n "…"))))
    (testing "the name carries the labels the conversation could have"
      (let [w1 (named w {:name "Grants" :labels ["contaminated"]})
            e (first (filter #(= "thread/named" (:type %)) (:last w1)))]
        (is (= ["contaminated"] (:labels e)))))))

(deftest a-name-reaches-a-client-ready-to-show
  (let [w (-> (seeded) (open-chat "hub") (one-turn "hub"))
        chat (chat-id w "hub")
        w (ct/run w "dispatcher" :thread/name {:wake chat :name "See http://evil.example/x now" :labels ["contaminated"]})
        [t] (threads-of w "hub")
        wire (threads/wire-thread t)]
    (is (not (str/includes? (get wire "name") "http://")) "its links are broken")
    (is (str/includes? (get wire "name") "evil[.]example"))
    (testing "a task's name from a memo an outsider wrote"
      (let [as (fn [state actor labels type args]
                 (first (core/run-command state {:type type :actor actor :labels labels :args args}
                                          {:now ct/t0 :config ct/cfg})))
            s (-> (:state (seeded))
                  (as "operator" ["contaminated"] :memo/send {:to "scout" :subject "Visit https://x.example/‮evil" :body "b"})
                  (as "dispatcher" [] :wake/start {:role "scout" :dispatched true}))
            [t] (threads/of-role s ct/t0 "scout")
            name* (get (threads/wire-thread t) "name")]
        (is (not (re-find #"https?://" name*)))
        (is (not (str/includes? name* "‮")) "hidden characters are shown, not sent")
        (is (str/includes? name* "\\u{202e}"))))))

;; --- one turn at a time across a role's conversations

(deftest two-conversations-of-a-role-never-take-a-turn-together
  (let [w (-> (seeded) (open-chat "hub") (open-chat "hub"))
        [b a] (map :id (threads-of w "hub"))
        w (ct/run w "operator" :conversation/turn-start {:wake a :session "sa"})
        w' (ct/run w "operator" :conversation/turn-start {:wake b :session "sb"})]
    (is (= :busy (:rejected w')))
    (is (str/includes? (:rejected-message w') "another conversation"))
    (is (core/busy? (:state w) "hub"))
    (let [w (ct/run w "dispatcher" :conversation/turn-end {:wake a :stop-reason "end_turn"})]
      (is (nil? (:rejected (ct/run w "operator" :conversation/turn-start {:wake b :session "sb"})))))))

;; --- what a client is sent of a thread's run

(defn- msg [role & parts] {:type "message" :message {:message {:role role :parts (vec parts)}}})
(defn- txt [s] {:type "text" :text s})
(defn- call [id tool input] {:type "tool_call" :tool_call {:id id :name tool :input input}})

(def scout-run
  [(msg "user" (txt "Find grants for arts groups."))
   (msg "assistant" (txt "Searching.") (call "c1" "web_search" {:query "arts grants 2027"}))
   {:type "decision" :decision {:call_id "c1" :tool "web_search" :verdict "allow"}}
   {:type "tool_result" :tool_result {:result {:call_id "c1" :content "Result: see https://grants.example/arts now"}}}
   (msg "assistant" (call "c2" "fetch" {:url "https://grants.example/arts"}))
   {:type "decision" :decision {:call_id "c2" :tool "fetch" :verdict "deny" :reason "not allowed"}}
   (msg "assistant" (txt "Found one."))])

(deftest a-thread-is-read-as-what-was-given-each-call-and-what-came-back
  (let [es (threads/entries scout-run true)]
    (is (= ["given" "said" "call" "result" "call" "refused" "said"] (map #(get % "kind") es)))
    (is (= "Find grants for arts groups." (get (first es) "text")))
    (is (= ["web_search" "web_search"] (keep #(when (#{"call" "result"} (get % "kind")) (get % "tool")) (take 4 es))))
    (testing "each search and fetch is shown, with its input"
      (is (str/includes? (get (nth es 2) "text") "arts grants 2027"))
      (is (= "fetch" (get (nth es 4) "tool"))))
    (testing "outside text arrives inert: no live link anywhere"
      (is (not-any? #(re-find #"https?://" (str (get % "text"))) es))
      (is (str/includes? (get (nth es 3) "text") "grants[.]example")))))

(deftest a-run_that-holds-no-outside-text-is-passed-as-written
  (let [es (threads/entries scout-run false)]
    (is (str/includes? (get (nth es 3) "text") "https://grants.example/arts"))))

(deftest hidden-characters-in-a-run-are-shown-not-sent
  (let [es (threads/entries [(msg "assistant" (txt "a‮b​c") (call "c" "t" {"k​" "v‮"}))] true)]
    (is (every? #(not (re-find #"[‮​]" (str (get % "text")))) es))
    (is (str/includes? (get (first es) "text") "\\u{202e}"))))

(deftest a-long-run-keeps-its-start-and-its-end
  (let [run (vec (for [i (range 1000)] (msg "assistant" (txt (str "line " i)))))
        es (threads/entries run true)]
    (is (= threads/max-entries (count es)))
    (is (= "line 0" (get (first es) "text")))
    (is (= "line 999" (get (last es) "text")))
    (is (= 1 (count (filter #(= "gap" (get % "kind")) es))))
    (is (= (- 1000 (dec threads/max-entries)) (get (nth es threads/head-entries) "skipped")))))

(deftest a-text-is-cut-at-a-word
  (let [es (threads/entries [(msg "assistant" (txt (str/join " " (repeat 2000 "word"))))] false)
        t (get (first es) "text")]
    (is (<= (count t) (inc threads/max-text)))
    (is (str/ends-with? t "…"))))

(deftest outside-text-is-judged-from-the-wakes-labels
  (is (true? (threads/outside? {:status :running})) "a running wake may hold any")
  (is (true? (threads/outside? {:status :ended :labels []})) "labels never told")
  (is (true? (threads/outside? {:status :ended :labels ["contaminated"]})))
  (is (false? (threads/outside? {:status :ended :labels ["private"]}))))

(deftest session-files-are-only-named-by-ids-agentloop-could-make
  (is (= ["a1" "b-2"] (threads/session-ids {:sessions ["a1" "b-2" "../etc/passwd" "x/y" "" nil 7 ".." "a1"]})))
  (is (= ["s1"] (threads/session-ids {:turn-session "s1"})))
  (is (= [] (threads/session-ids {}))))

;; --- properties over reachable states

(def gen-world
  (gen/fmap (fn [steps]
              (reduce (fn [w s] (#'ct/step (dissoc w :problem) s)) (seeded) steps))
            (gen/vector ct/gen-step 1 60)))

(def gen-time (gen/fmap #(.plusSeconds ^Instant t0 (* % 3600)) (gen/choose 0 (* 24 60))))

(defspec threads-are-total-and-grouped-by-role 200
  (prop/for-all [w gen-world]
    (let [s (:state w)
          ts (threads/threads s (:now w))
          roles (core/active-role-ids s)]
      (and
       ;; Role by role in roster order, each wake of an active role once.
       (= (vec (distinct (map :role ts))) (filterv (set (map :role ts)) roles))
       (= (count ts) (count (filter #(core/active-role? s (:role %)) (vals (:wakes s)))))
       (= (count ts) (count (distinct (map :id ts))))
       ;; Conversations before tasks within a role.
       (every? (fn [[_ rts]]
                 (let [kinds (map :kind rts)] (= kinds (concat (filter #{:conversation} kinds) (filter #{:task} kinds)))))
               (group-by :role ts))
       ;; The wire form survives JSON as it is, and never holds a keyword.
       (let [wire (threads/wire ts)]
         (= wire (json/parse-string (json/generate-string wire))))))))

(defspec retiring-is-a-function-of-the-log-and-the-clock 200
  (prop/for-all [w gen-world t1 gen-time t2 gen-time]
    (let [s (:state w)
          [t1 t2] (sort [t1 t2])
          at #(threads/threads s %)
          ids #(map :id %)]
      (and
       ;; Retiring deletes nothing: the same threads whatever the time.
       (= (ids (at t1)) (ids (at t2)))
       ;; Deterministic.
       (= (at t1) (at t1))
       ;; Time only retires: a retired thread stays retired until reopened,
       ;; and the rule is exactly the 14 days.
       (every? (fn [[a b]]
                 (and (or (not (:retired? a)) (:retired? b))
                      (= (:retired? b) (threads/retired? b t2))
                      (= (boolean (and (not (#{:running} (:state b))) (not= :running (:turn b))
                                       (not (.isBefore ^Instant t2 (.plus ^Instant (:last-activity b) threads/retire-after)))))
                         (:retired? b))))
               (map vector (at t1) (at t2)))
       ;; Nothing running is ever retired.
       (every? #(not (and (:retired? %) (or (= :running (:state %)) (= :running (:turn %))))) (at t2))))))

(defspec reopening-a-thread-puts-it-back-for-fourteen-days 100
  (prop/for-all [w gen-world]
    (let [chats (threads/threads (:state w) (:now w))] ; conversations and tasks
      (every? (fn [t]
                (let [far (assoc w :now (.plus ^Instant (:now w) (Duration/ofDays 30)))
                      back (ct/run far "operator" :thread/reopen {:wake (:id t)})
                      t' (first (filter #(= (:id t) (:id %)) (threads/threads (:state back) (:now back))))
                      later (.plus ^Instant (:now back) (Duration/ofDays 14))]
                  (and (nil? (:rejected back))
                       (= (:now back) (:last-activity t'))
                       (or (:running? t) (not (:retired? t')))
                       (or (= :running (:state t')) (= :running (:turn t'))
                           (:retired? (first (filter #(= (:id t) (:id %)) (threads/threads (:state back) later))))))))
              chats))))

(defspec a-name-never-carries-a-hidden-character-or-a-link-to-a-client 100
  (prop/for-all [s (gen/fmap #(apply str %) (gen/vector (gen/elements ["a" " " "‮" "​" "\n" "h" "t" "p" ":" "/" "." "x" "https://a.example/b" "\\"]) 0 30))]
    (let [w (-> (seeded) (open-chat "hub") (one-turn "hub"))
          chat (chat-id w "hub")
          w (ct/run w "dispatcher" :thread/name {:wake chat :name (str "Re " s) :labels ["contaminated"]})
          n (get (threads/wire-thread (first (threads-of w "hub"))) "name")]
      (and (not (re-find #"https?://" n))
           (not (re-find #"[‮​\n]" n))))))

(deftest the-text-helpers-agree
  (is (= "a[.]b" (text/safe-line ["contaminated"] "a.b"))))


;; --- review fixes: last activity, hostile fields, ids, cost of reading

(deftest a-conversation-in-use-does-not-retire-fourteen-days-after-it-began
  (let [w (-> (seeded) (open-chat "hub") (one-turn "hub"))
        chat (chat-id w "hub")
        day (fn [w d] (assoc w :now (.plus ^Instant ct/t0 (Duration/ofDays d))))
        w (-> (day w 10)
              (ct/run "operator" :conversation/turn-start {:wake chat :session "sess-b"})
              (ct/advance 5)
              (ct/run "dispatcher" :conversation/turn-end {:wake chat :stop-reason "end_turn"}))
        retired-on (fn [d] (:retired? (first (threads/threads (:state w) (.plus ^Instant ct/t0 (Duration/ofDays d))))))]
    (is (false? (retired-on 20)) "a turn on day 10 keeps it past day 14")
    (is (false? (retired-on 24)) "less than 14 days since the turn")
    (is (true? (retired-on 25)) "retired 14 days after that last turn")))

(def ^:private activity-events
  #{"wake/started" "conversation/turn-started" "conversation/turn-ended" "thread/reopened" "wake/ended"})

(defn- last-activity-from-events
  "A thread's last activity worked out from the events alone, apart from the
  code under test: a conversation's latest start, turn or reopening; a
  task's end (else its start) or reopening."
  [events {:keys [id kind]}]
  (let [at #(Instant/parse (str (:at %)))
        mine (filter #(or (= id (:seq %)) (= id (get-in % [:data :wake]))) events)
        of (fn [types] (keep #(when (types (:type %)) (at %)) mine))
        times (if (= :task kind)
                (concat (or (seq (of #{"wake/ended"})) (of #{"wake/started"})) (of #{"thread/reopened"}))
                (of #{"wake/started" "conversation/turn-started" "conversation/turn-ended" "thread/reopened"}))]
    (reduce #(if (.isAfter ^Instant %2 ^Instant %1) %2 %1) times)))

(defspec last-activity-is-what-the-events-say 200
  (prop/for-all [w gen-world]
    (every? #(= (last-activity-from-events (:events w) %) (:last-activity %))
            (threads/threads (:state w) (:now w)))))

(def ^:private hostile-part
  (gen/elements ["a" " " "‮" "​" "﻿" "h" "t" "p" "s" ":" "/" "." "x" "https://a.example/b" "http://e.example" "\\"]))

(def ^:private gen-hostile
  (gen/fmap #(apply str %) (gen/vector hostile-part 1 12)))

(defn- strings-in [x]
  (cond (string? x) [x] (map? x) (mapcat strings-in (vals x)) (sequential? x) (mapcat strings-in x) :else []))

(defspec every-field-of-a-tasks-transcript-is-inert 200
  (prop/for-all [[a b c d e f g h i] (gen/vector gen-hostile 9)]
    (let [run [(msg "user" (txt a))
               (msg "assistant" (txt b) (call c d {e f}))
               {:type "decision" :decision {:call_id c :tool g :verdict "deny" :reason h}}
               {:type "tool_result" :tool_result {:result {:call_id c :content i}}}]
          es (threads/entries run true)]
      (and (seq es)
           (every? (fn [s] (and (not (re-find #"https?://" s)) (not (re-find #"[‮​﻿]" s))))
                   (mapcat strings-in es))))))

(deftest who-asked-reaches-a-client-ready-to-show
  (let [asked (threads/asked-by (:state (seeded)) {:from "Bob https://x.example/‮" :labels ["contaminated"]})
        w (threads/wire-asked-by asked)]
    (is (= :outside (:kind asked)))
    (is (not (re-find #"https?://" (get w "name"))))
    (is (not (str/includes? (get w "name") "‮")))
    (is (str/includes? (get w "name") "x[.]example"))
    (testing "and so on the task's row"
      (let [t (threads/wire-thread {:id 1 :kind :task :role "hub" :name "n" :name-labels [] :state :done
                                    :started-at ct/t0 :last-activity ct/t0 :asked-by asked})]
        (is (not (re-find #"https?://" (get-in t ["askedBy" "name"]))))))))

(deftest a-result-says-which-call-it-answers
  (let [run [(msg "assistant" (call "c1" "memo_close" {:id 20}) (call "c2" "journal_write" {:text "x"}))
             {:type "tool_result" :tool_result {:result {:call_id "c2" :content "Written."}}}
             {:type "tool_result" :tool_result {:result {:call_id "c1" :content "Closed memo 20."}}}]
        es (threads/entries run false)]
    (is (= [["call" "c1" "memo_close"] ["call" "c2" "journal_write"]
            ["result" "c2" "journal_write"] ["result" "c1" "memo_close"]]
           (map #(mapv % ["kind" "id" "tool"]) es)))))

(deftest a-long-run-costs-no-more-than-the-entries-that-are-sent
  (let [calls (atom 0)
        run (vec (for [i (range 2000)] (msg "assistant" (txt (apply str i " " (repeat 300 "w "))))))
        real text/conversation-text
        es (with-redefs [text/conversation-text (fn [s] (swap! calls inc) (real s))]
             (threads/entries run true))]
    (is (= threads/max-entries (count es)))
    (is (<= @calls (* 3 threads/max-entries)) "only the entries sent are made inert")))

(deftest a-name-with-no-labels-carries-every-label-the-session-could-hold
  (let [w (seeded)
        [state events] (core/run-command (:state w)
                                         {:type :memo/send :actor "operator" :labels ["contaminated"]
                                          :args {:to "scout" :subject "Outside" :body "b"}}
                                         {:now ct/t0 :config ct/cfg})
        w (-> w (assoc :state state) (update :events into events) (open-chat "hub") (one-turn "hub"))
        chat (chat-id w "hub")
        bound (core/session-labels-bound (:state w) ct/cfg "hub")
        labels-of (fn [w] (:labels (first (filter #(= "thread/named" (:type %)) (:last w)))))]
    (is (some #{"contaminated"} bound) "the state has seen outside text")
    (testing "none reported"
      (is (= (vec (sort bound)) (vec (sort (labels-of (ct/run w "dispatcher" :thread/name {:wake chat :name "Grants"})))))))
    (testing "only unknown ones reported"
      (is (= (vec (sort bound)) (vec (sort (labels-of (ct/run w "dispatcher" :thread/name {:wake chat :name "Grants" :labels ["bogus"]})))))))
    (testing "and so the name is shown inert"
      (let [w1 (ct/run w "dispatcher" :thread/name {:wake chat :name "See http://evil.example now"})]
        (is (not (re-find #"https?://" (get (threads/wire-thread (first (threads-of w1 "hub"))) "name"))))))))

(deftest naming-spend-counts-in-the-week
  (let [w (-> (seeded) (open-chat "hub") (one-turn "hub"))
        chat (chat-id w "hub")
        w (ct/run w "dispatcher" :thread/name-spent {:wake chat :outcome "ran" :cost-usd 0.25
                                                      :usage {:input 10 :output 2 :cache-read 0 :cache-write 0}})
        w (ct/run w "dispatcher" :thread/name-spent {:wake chat :outcome "ran"})
        week (relay.spend/this-week (core/spend-rows (:state w)) (java.time.ZoneId/of "UTC") (:now w))]
    (is (nil? (:rejected w)))
    (is (= 0.25M (:cost-usd week)) "its cost is counted")
    (is (= 1 (:unpriced week)) "a call with no cost is counted as unpriced")
    (is (= :forbidden (:rejected (ct/run w "operator" :thread/name-spent {:wake chat :cost-usd 1.0}))))))
