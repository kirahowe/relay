(ns relay.recall-test
  "Recall: BM25 over what relay already keeps (closed memos with their
  outcomes, journals, docs, facts), every hit labelled with its item's
  labels and sources, and the top few in a wake's prompt (I3)."
  (:require [clojure.set :as set]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [relay.config :as config]
            [relay.core :as core]
            [relay.dispatch :as dispatch]
            [relay.prompt :as prompt]
            [relay.tools :as tools])
  (:import (java.time Instant)))

(def t0 (Instant/parse "2026-10-14T12:00:00Z"))

(def cfg (config/resolve-config {:timezone "UTC"
                                 :default-harness :agentloop
                                 :harnesses {:agentloop {:kind :agentloop :api-key-command ["true"]}}
                                 :max-attempts 2
                                 :dead-letter-handler "hub"
                                 :grants {"hub" {:may-add true}
                                          "scout" {:public true}}}))

(defn- run [w actor labels type args & {:keys [public]}]
  (let [command (cond-> {:type type :actor actor :args args :labels labels}
                  public (assoc :public true))
        command (if-let [wake (and (not public) (not= "operator" actor) (not= "dispatcher" actor)
                                   (core/working-wake (:state w) actor))]
                  (assoc command :session-wake (:id wake))
                  command)
        [state events] (core/run-command (:state w) command {:now (:now w) :config cfg})]
    (assoc w :state state :events (into (:events w) events))))

(defn- world []
  (-> {:state core/empty-state :now t0 :events []}
      (run "operator" [] :role/add {:id "hub" :title "Hub" :instructions "Run relay."})
      (run "operator" [] :role/add {:id "clerk" :title "Clerk" :instructions "File things."})
      (run "operator" [] :role/add {:id "scout" :title "Scout" :instructions "Search the web." } :public true)))

(defn- wake-for [w role]
  (run w "dispatcher" [] :wake/start {:role role}))

(defn- end-wake [w role]
  (if-let [wake (core/working-wake (:state w) role)]
    (run w "dispatcher" [] :wake/end {:wake (:id wake) :outcome "ran" :exit 0 :session (str "s" (:id wake)) :said "ok"})
    w))

(defn- close-memo
  "Sends a memo to `to`, runs a wake for it and closes it with `outcome`."
  [w from to subject body outcome labels]
  (let [w (run w from [] :memo/send {:to to :subject subject :body body})
        id (apply max (keys (:memos (:state w))))
        w (wake-for w to)]
    (-> w (run to labels :memo/close {:memo id :outcome outcome}) (end-wake to))))

(defn- hit-ids [hits] (mapv (juxt :kind :id) hits))

(def recall* #(core/recall (:state %1) cfg %2 %3 {}))

(deftest finds-a-closed-memos-outcome-and-not-an-open-memo
  (let [w (-> (world)
              (close-memo "operator" "clerk" "Dentist" "Book Dr Okafor." "Booked the cleaning for Thursday." ["private"])
              (run "operator" [] :memo/send {:to "clerk" :subject "Cleaning reminder" :body "Remind me about the cleaning."}))
        hits (recall* w "clerk" "cleaning")]
    (testing "the closed memo is found by a word only its outcome holds"
      (is (= [[:memo 4]] (hit-ids (recall* w "clerk" "Thursday")))))
    (testing "an open memo is not recalled"
      (is (= [[:memo 4]] (hit-ids hits))))
    (is (= "Booked the cleaning for Thursday." (:outcome (first hits))))))

(deftest finds-a-journal-entry-older-than-the-last-three
  (let [w (reduce (fn [w t] (run w "clerk" ["private"] :journal/write {:text t}))
                  (world)
                  ["Kira prefers the 9am slot at Okafor's." "Filed receipts." "Filed more receipts." "Called the bank."])]
    (is (not-any? #(str/includes? (:text %) "9am") (core/prompt-journal (:state w) cfg "clerk"))
        "the entry is past the journal tail the prompt shows")
    (is (= ["Kira prefers the 9am slot at Okafor's."] (map :text (recall* w "clerk" "9am slot"))))))

(deftest a-role-reads-its-own-journal-and-the-steward-reads-all
  (let [w (-> (world)
              (run "clerk" ["private"] :journal/write {:text "Marmalade recipe is in the folder."})
              (run "hub" ["private"] :journal/write {:text "Marmalade jars arrive Friday."}))]
    (is (= ["clerk"] (map :owner (recall* w "clerk" "marmalade"))))
    (is (= #{"clerk" "hub"} (set (map :owner (recall* w "hub" "marmalade")))))))

(deftest finds-docs-and-facts-with-refs-to-them
  (let [w (-> (world)
              (run "operator" [] :doc/put {:path "household/insurance.md" :content "The policy renews every March with Northwind."})
              (run "operator" [] :fact/add {:text "The insurer is Northwind." :topic "household"}))
        hits (recall* w "clerk" "Northwind renewal")]
    (is (= #{:doc :fact} (set (map :kind hits))))
    (is (every? #(some? (tools/hit-ref %)) hits))
    (is (= "[[doc:household/insurance.md]]" (tools/hit-ref (first (filter #(= :doc (:kind %)) hits)))))))

(deftest hits-carry-their-items-labels-and-sources
  (let [w (-> (world)
              (run "clerk" ["contaminated" "private"] :journal/write {:text "The landlord page said to pay rent early."}))
        [hit] (recall* w "clerk" "landlord rent")]
    (is (= #{"contaminated" "private"} (set (:labels hit))))
    (is (= ["contaminated"] (:sources hit)))))

(deftest a-public-role-gets-only-public-items
  (let [w (-> (world)
              (run "clerk" ["private"] :journal/write {:text "Mortgage balance is large."})
              (run "operator" [] :fact/add {:text "The mortgage lender is Harbour Bank."})
              (run "operator" [] :fact/add {:text "The mortgage rate is public knowledge." :topic "rates"} :public true)
              (run "operator" [] :doc/put {:path "notes/mortgage.md" :content "Mortgage details."}))
        hits (core/recall (:state w) cfg "scout" "mortgage" {:public true})]
    (is (= [:fact] (map :kind hits)) "only the fact written with --public")
    (is (= "The mortgage rate is public knowledge." (:text (first hits))))
    (is (not-any? #(core/private? (:labels %)) hits))
    (is (= 4 (count (core/recall (:state w) cfg "hub" "mortgage" {}))) "the steward finds the rest")))

(deftest a-public-role-never-sees-an-outcome
  (let [w (-> (world)
              (run "operator" [] :memo/send {:to "scout" :subject "Rates" :body "Mortgage rates?"} :public true)
              (wake-for "scout")
              (run "scout" [] :memo/close {:memo 4 :outcome "Mortgage secrets, ferry."})
              (end-wake "scout"))
        public #(core/recall (:state w) cfg "scout" % {:public true})]
    (is (= [[:memo 4]] (hit-ids (public "mortgage"))))
    (is (nil? (:outcome (first (public "mortgage")))))
    (is (empty? (public "secrets ferry")) "its words match nothing")
    (is (= "Mortgage secrets, ferry." (:outcome (first (recall* w "scout" "secrets")))) "the reader of a private role sees it")))

(deftest a-public-recall-leaves-out-a-memo-that-was-not-sent-public
  (let [w (-> (world)
              (close-memo "operator" "clerk" "Rates" "Mortgage rates?" "Mortgage answer." ["private"]))]
    (is (= [[:memo 4]] (hit-ids (recall* w "clerk" "mortgage"))) "the private reader finds it")
    (is (empty? (core/recall (:state w) cfg "clerk" "mortgage" {:public true})))
    (is (empty? (core/recall (:state w) cfg "hub" "mortgage" {:public true})))
    (is (empty? (core/recall-items (:state w) cfg "hub" true)))))

(deftest a-wake-prompt-carries-the-top-hits-and-their-labels
  (let [w (-> (world)
              (close-memo "operator" "clerk" "Dentist" "Book Dr Okafor." "Booked Okafor for Thursday at 9am." ["contaminated" "private"])
              (run "operator" [] :memo/send {:to "clerk" :subject "Dentist again" :body "When is the Okafor appointment?"}))
        state (:state w)
        wake {:id 99 :role "clerk" :harness "agentloop" :memos [(apply max (keys (:memos state)))]}
        sys {:data-dir "/nowhere" :config cfg}
        request (dispatch/wake-request sys state wake {:shared "Shared." :now t0 :relay-bin "relay" :data-path "/nowhere"})]
    (is (str/includes? (:prompt request) "[[memo:4]]"))
    (is (str/includes? (:prompt request) "Booked Okafor for Thursday"))
    (is (set/subset? #{"contaminated" "private"} (set (core/wake-labels state cfg wake))))
    (is (contains? (set (get-in request [:policy :labels])) "contaminated"))))

(deftest the-prompt-cuts-long-hits-and-lists-at-most-three
  (let [long (apply str (repeat 400 "okafor "))
        w (reduce (fn [w i] (run w "clerk" ["private"] :journal/write {:text (str "Okafor visit " i " " long)}))
                  (world) (range 6))
        hits (core/recall (:state w) cfg "clerk" "okafor" {:limit core/wake-recall-hits})
        text (prompt/wake {:role {:title "Clerk" :id "clerk"} :memos [] :now t0 :zone (java.time.ZoneId/of "UTC")
                           :recall (mapv #(assoc % :ref (tools/hit-ref %)) hits)})]
    (is (= 3 (count (re-seq #"\[\[journal:" text))))
    (is (< (count text) 2500))))

(deftest stopwords-alone-match-nothing
  (let [w (-> (world) (run "clerk" ["private"] :journal/write {:text "Went to the shop for the bread."}))]
    (is (empty? (recall* w "clerk" "the for to")))
    (is (= "" (core/recall-query "the for to")))))

;; --- I3 as a property

(def vocab ["okafor" "bread" "rent" "mortgage" "cello" "grant" "ferry"])

(def gen-labels (gen/elements [[] ["private"] ["contaminated"] ["contaminated" "private"]]))

(def gen-op
  (gen/frequency
   [[4 (gen/tuple (gen/return :journal) (gen/elements ["hub" "clerk"]) gen-labels (gen/elements vocab))]
    [3 (gen/tuple (gen/return :fact) gen-labels (gen/elements vocab) gen/boolean)]
    [2 (gen/tuple (gen/return :doc) gen-labels (gen/elements vocab) gen/boolean)]
    [4 (gen/tuple (gen/return :memo) (gen/elements ["hub" "clerk"]) gen-labels (gen/elements vocab) gen/boolean)]]))

(def marker-re #"zq\d+q")

(defn- apply-op [[w markers n] [kind & args]]
  (let [m (str "zq" n "q")]
    (case kind
      :journal (let [[who labels word] args]
                 [(run w who labels :journal/write {:text (str word " " m)}) (assoc markers m labels) (inc n)])
      :fact (let [[labels word public] args
                  labels (if public (remove #{"private"} labels) labels)]
              [(run w "operator" labels :fact/add {:text (str word " " m)} :public public)
               (assoc markers m labels) (inc n)])
      :doc (let [[labels word public] args
                 labels (if public (remove #{"private"} labels) labels)]
             [(run w "operator" labels :doc/put {:path (str "d" n ".md") :content (str word " " m)} :public public)
              (assoc markers m labels) (inc n)])
      :memo (let [[to labels word public] args
                  w (run w "operator" [] :memo/send {:to to :subject (str word " " m) :body "x"} :public public)
                  id (apply max (keys (:memos (:state w))))
                  w (wake-for w to)
                  w (run w to labels :memo/close {:memo id :outcome (str word " zq" (inc n) "q")})
                  w (end-wake w to)]
              [w (assoc markers m [] (str "zq" (inc n) "q") labels) (+ n 2)]))))

(defspec every-hit-carries-its-items-labels-and-a-public-role-gets-only-public-ones 60
  (prop/for-all [ops (gen/vector gen-op 1 14)
                 word (gen/elements vocab)]
    (let [[w markers _] (reduce apply-op [(world) {} 0] ops)
          state (:state w)]
      (and
       ;; Each marker found in a hit was written with labels the hit carries,
       ;; and relay content adds private unless it is public.
       (every? (fn [h]
                 (let [text (str (:title h) " " (:text h) " " (:outcome h))
                       labels (set (:labels h))]
                   (every? (fn [mk] (set/subset? (set (get markers mk)) labels))
                           (re-seq marker-re text))))
               (core/recall state cfg "hub" word {}))
       ;; Sources are what the labels name.
       (every? #(= (:sources %) (vec (sort (filter (fn [l] (or (= "contaminated" l) (str/includes? l ":"))) (:labels %)))))
               (core/recall state cfg "hub" word {}))
       ;; A public role is never shown private, nor counts it.
       (every? #(not (core/private? (:labels %))) (core/recall state cfg "scout" word {:public true}))
       ;; The public filter holds for whichever role asks, memos included:
       ;; the memos here go to private roles and none was sent --public
       ;; unless the generator said so.
       (every? (fn [role]
                 (every? #(and (not (core/private? (:labels %)))
                               (or (not= :memo (:kind %))
                                   (:public (core/memo state (:id %)))))
                         (core/recall state cfg role word {:public true})))
               ["hub" "clerk" "scout"])
       ;; A wake's labels hold the union of the hits its prompt carries.
       (let [ids (vec (keys (:memos state)))
             wake {:id 999 :role "hub" :memos (vec (take 1 ids))}
             hits (core/prompt-recall state cfg wake)]
         (set/subset? (set (mapcat :labels hits)) (set (core/wake-labels state cfg wake))))))))
