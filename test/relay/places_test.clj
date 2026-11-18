(ns relay.places-test
  "Placement: where surfaces are placed, as events in the log and a fold
  (relay.places), and the commands, tool arguments and client protocol
  that carry it."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check :as tc]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [relay.cards :as cards]
            [relay.core :as core]
            [relay.core-test :refer [cfg t0]]
            [relay.inbound :as inbound]
            [relay.log :as log]
            [relay.places :as places]
            [relay.tools :as tools]
            [relay.workspace :as workspace]))

(defn- check [n property]
  (let [result (tc/quick-check n property)]
    (is (:pass? result) (pr-str (select-keys result [:seed :shrunk :fail])))))

(defn- refusal [f]
  (try (f) nil
       (catch clojure.lang.ExceptionInfo e
         (if (:relay/rejected (ex-data e)) (ex-message e) (throw e)))))

;; --- I2: placement folds

(def titles ["Grants" "grants " "Trips" "Home  work" "Reading"])

(def gen-place
  (gen/one-of [(gen/fmap (fn [t] {:kind "page" :title t}) (gen/elements titles))
               (gen/fmap (fn [n] {:kind "page" :page n}) (gen/choose 1 40))]))

(def gen-event
  (gen/let [type (gen/elements ["place/added" "place/moved" "place/removed"])
            card (gen/one-of [(gen/choose 1 8) (gen/return nil)])
            place gen-place
            to (gen/one-of [(gen/choose -2 6) (gen/return nil)])
            labels (gen/elements [[] ["contaminated"]])]
    {:type type :labels labels
     :data (cond-> {:place place} card (assoc :card card) to (assoc :to to))}))

(def gen-events
  (gen/fmap (fn [es] (vec (map-indexed (fn [i e] (assoc e :seq (+ 10 i))) es)))
            (gen/vector gen-event 0 40)))

(defn- world
  "Cards 1 to 3 are active surfaces; 4 is an archived surface, 5 an active
  checklist, and 6 to 8 are not there at all."
  []
  (let [surface {:kind "surface" :status :active}]
    {1 surface 2 surface 3 surface
     4 (assoc surface :status :archived)
     5 {:kind "checklist" :status :active}}))

(defn- folded [events] (reduce places/fold places/empty-places events))

(deftest i2-the-arrangement-names-only-active-cards-each-on-one-page
  (check 400
         (prop/for-all [events gen-events]
           (let [cards (world)
                 live (set (keep (fn [[id c]] (when (= :active (:status c)) id)) cards))
                 arr (places/arrangement (folded events) cards)
                 pages (rest arr)]
             (and (= "board" (:id (first arr)))
                  (every? (fn [p] (every? live (:cards p))) pages)
                  (every? (fn [p] (and (seq (:cards p)) (= (:cards p) (vec (distinct (:cards p)))))) pages)
                  (= (map :id pages) (distinct (map :id pages)))
                  ;; a card is on one page
                  (let [placed (mapcat :cards pages)] (= placed (distinct placed)))
                  ;; a card the board holds is on no page
                  (empty? (filter (set (mapcat :cards pages)) (:cards (first arr)))))))))

(deftest i2-folding-is-deterministic
  (check 200
         (prop/for-all [events gen-events]
           (let [a (folded events)]
             (and (= a (folded events))
                  (= (places/arrangement a (world)) (places/arrangement (folded events) (world)))
                  ;; and a prefix folds the same either way it is reached
                  (= (folded (take 5 events)) (reduce places/fold places/empty-places (take 5 events))))))))

(deftest i2-a-card-that-leaves-and-comes-back-keeps-its-place
  (let [es [{:seq 10 :type "place/added" :labels [] :data {:card 1 :place {:kind "page" :title "Grants"}}}]
        places (folded es)
        gone (assoc-in (world) [1 :status] :archived)]
    (is (= ["board"] (map :id (places/arrangement places gone))))
    (is (= ["board" "page-10"] (map :id (places/arrangement places (world)))))))

(deftest events-fold-as-the-spec-says
  (let [add (fn [seq card title & [to]]
              {:seq seq :type "place/added" :labels [] :data (cond-> {:card card :place {:kind "page" :title title}} to (assoc :to to))})
        places (folded [(add 10 1 "Grants") (add 11 2 "Trips")])]
    (testing "a page's id is the seq of the event that made it, and a title finds it again"
      (is (= [10 11] (map :id (:pages places))))
      (is (= [10] (map :id (:pages (folded [(add 10 1 "Grants") (add 11 2 " grants")]))))))
    (testing "move puts a page among the pages, kept in range"
      (let [mv (fn [to] (folded [(add 10 1 "Grants") (add 11 2 "Trips")
                                 {:seq 12 :type "place/moved" :labels [] :data {:place {:kind "page" :page 11} :to to}}]))]
        (is (= [11 10] (map :id (:pages (mv 0)))))
        (is (= [10 11] (map :id (:pages (mv 1)))))
        (is (= [10 11] (map :id (:pages (mv 99)))))))
    (testing "remove takes a card off, and the page goes with it"
      (let [gone (reduce places/fold places
                         [{:seq 12 :type "place/removed" :labels [] :data {:place {:kind "page" :page 10} :card 1}}])]
        (is (= [11] (map :id (:pages gone))))
        (is (= [2] (map :card (:pages gone))))))
    (testing "a page's title keeps the labels of the event that wrote it"
      (is (= ["contaminated"]
             (get-in (folded [(assoc (add 10 1 "Grants") :labels ["contaminated"])]) [:pages 0 :title :labels]))))))

;; --- deciding

(deftest decide-checks-the-op-against-the-cards
  (let [cards (world)
        places (folded [{:seq 10 :type "place/added" :labels [] :data {:card 1 :place {:kind "page" :title "Grants"}}}])
        d #(places/decide %1 cards %2)]
    (is (= ["place/added" {:card 2 :place {:kind "page" :title "Trips"}}]
           (d places {:op "place" :card 2 :place {"page" "Trips"}})))
    (testing "a title that names a page finds it, spaces and case aside, and the new card takes the page"
      (is (= ["place/added" {:card 2 :place {:kind "page" :page 10}}]
             (d places {:op "place" :card 2 :place {"page" " GRANTS "}}))))
    (testing "any active card is placed, and the refusal for the rest says what to do"
      (is (= ["place/added" {:card 5 :place {:kind "page" :title "A"}}]
             (d places {:op "place" :card 5 :place {"page" "A"}})))
      (is (str/includes? (refusal #(d places {:op "place" :card 4 :place {"page" "A"}})) "restore an archived card"))
      (is (str/includes? (refusal #(d places {:op "place" :card 99 :place {"page" "A"}})) "Read `cards`")))
    (testing "placing where it already is changes nothing"
      (is (nil? (d places {:op "place" :card 1 :place {"page" "Grants"}}))))
    (testing "a place is a title or an id, and nothing else"
      (is (some? (refusal #(d places {:op "place" :card 2 :place {"home" true}}))))
      (is (some? (refusal #(d places {:op "place" :card 2 :place {"page" "a\nb"}}))))
      (is (some? (refusal #(d places {:op "place" :card 2 :place "Grants"}))))
      (is (some? (refusal #(d places {:op "place" :card 2 :place {"page" (apply str (repeat 41 "x"))}})))))
    (testing "move and unplace need a page that is there"
      (is (str/includes? (refusal #(d places {:op "move" :place {"page" "Nope"} :to 0})) "no such page"))
      (is (= ["place/removed" {:place {:kind "page" :page 10}}]
             (d places {:op "unplace" :place {"id" "page-10"}})))
      (is (= ["place/removed" {:place {:kind "page" :page 10} :card 1}]
             (d places {:op "unplace" :card 1}))))
    (testing "at most max-pages pages"
      (let [many (folded (for [i (range places/max-pages)]
                           {:seq (+ 10 i) :type "place/added" :labels []
                            :data {:card (+ 20 i) :place {:kind "page" :title (str "P" i)}}}))
            all (into cards (for [i (range places/max-pages)] [(+ 20 i) {:kind "note" :status :active}]))]
        (is (str/includes? (refusal #(places/decide many all {:op "place" :card 2 :place {"page" "One more"}})) "at most"))
        (is (some? (places/decide many all {:op "place" :card 20 :place {"page" "P1"}}))
            "an existing page is not a new one")))))

;; --- through relay.core

(def packing
  {:kind "surface" :title "Grants"
   :components [{"id" "root" "component" "Text" "text" "Grants to apply for"}]
   :data {}})

(defn- run [state actor type args & [labels]]
  (core/run-command state {:type type :actor actor :args args :labels labels} {:now t0 :config cfg}))

(defn- seeded []
  (first (run core/empty-state "operator" :role/add {:id "hub" :title "Hub" :instructions "Run relay."})))

(deftest a-card-added-for-a-page-is-placed-by-the-next-event
  (let [[state events] (run (seeded) "hub" :card/add (assoc packing :place {"page" "Grants"}))
        arr (core/arrangement state "steward")]
    (is (= ["card/added" "place/added"] (map :type events)))
    (is (= [["board" []] ["page-" [(:seq (first events))]]]
           (map (fn [p] [(str/replace (:id p) #"\d+" "") (:cards p)]) arr)))
    (is (= "Grants" (get-in (second arr) [:title :text])))))

(deftest a-card-refused-for-its-place-is-not-added
  (let [state (seeded)]
    (is (some? (refusal #(run state "hub" :card/add (assoc packing :place {"home" true})))))
    (is (some? (refusal #(run state "hub" :card/add {:kind "note" :title "n" :text "x" :place {"page" "Board"}}))))
    (is (empty? (:cards state)))))

(deftest a-role-places-moves-and-unplaces-with-card-op
  (let [[state e1] (run (seeded) "hub" :card/add (assoc packing :place {"page" "Grants"}))
        id (:seq (first e1))
        [state] (run state "hub" :card/add (assoc packing :title "Trips" :place {"page" "Trips"}))
        ids #(map :id (rest (core/arrangement % "steward")))
        [moved] (run state "hub" :place/op {:op "move" :card (+ id 2) :to 0})
        [off] (run moved "hub" :place/op {:op "unplace" :card id :place {"page" "Grants"}})]
    (is (= 2 (count (ids state))))
    (is (= (reverse (ids state)) (ids moved)))
    (is (= 1 (count (ids off))))
    (testing "an unplaced card is on the board again"
      (is (= [id] (:cards (first (core/arrangement off "steward"))))))))

(defn- with-relay
  "Calls (f sys) with a relay on artificial data: hub, and scout, a public role."
  [f]
  (let [dir (str (fs/create-temp-dir {:prefix "relay-places"}))
        data (str dir "/data")]
    (log/init! data)
    (spit (str data "/relay.edn")
          (pr-str {:timezone "UTC" :default-harness :a
                   :harnesses {:a {:kind :agentloop :api-key-command ["true"] :bin "/nonexistent"}}
                   :grants {"scout" {:public true :tools []}}}))
    (try
      (let [sys (inbound/system data)]
        (inbound/submit! sys {:type :role/add :actor "operator" :args {:id "hub" :title "hub" :instructions "x"}})
        (inbound/submit! sys {:type :role/add :actor "operator" :public true
                              :args {:id "scout" :title "Scout" :instructions "Search."}})
        (f sys))
      (finally (fs/delete-tree dir)))))

(deftest the-card-tools-place-a-surface
  (with-relay
    (fn [sys]
      (let [props #(set (keys (get-in tools/builtin [% :parameters :properties])))]
        (is (contains? (props "card_add") :place))
        (is (every? (props "card_op") [:place :to]))
        (is (every? (set (get-in tools/builtin ["card_op" :parameters :properties :op :enum])) places/ops)))
      (let [added (tools/call! sys "hub" "card_add" (assoc packing :place {:page "Grants"}) [])
            id (parse-long (second (re-find #"Added card (\d+)" (:ok added))))
            pages #(core/arrangement (inbound/current-state sys) "steward")]
        (is (= ["board" "page"] (map #(str/replace (:kind %) #"\d+" "") (pages))))
        (is (= [id] (:cards (second (pages)))))
        (testing "a role puts a second screen on another page, and moves its page first"
          (let [r (tools/call! sys "hub" "card_add" (assoc packing :title "Trips" :place {:page "Trips"}) [])
                id2 (parse-long (second (re-find #"Added card (\d+)" (:ok r))))]
            (is (= {:ok (str "Moved the page of card " id2 ".") :labels []}
                   (tools/call! sys "hub" "card_op" {:card id2 :op "move" :to 0} [])))
            (is (= [[id2] [id]] (map :cards (rest (pages)))))
            (is (= "That changes nothing."
                   (:ok (tools/call! sys "hub" "card_op" {:card id2 :op "move" :to 0} []))))
            (is (= {:ok (str "Took off its page card " id2 ".") :labels []}
                   (tools/call! sys "hub" "card_op" {:card id2 :op "unplace"} [])))
            (is (= [[id]] (map :cards (rest (pages)))))))
        (testing "a refusal comes back as text"
          (is (str/includes? (:error (tools/call! sys "hub" "card_op" {:card id :op "place" :place {:home true}} []))
                             "A place is")))))))

(deftest a-public-role-cannot-place
  (with-relay
    (fn [sys]
      (is (not-any? (set (keys (tools/offered (:config sys) "scout"))) ["card_add" "card_op"]))
      (is (thrown-with-msg? Exception #"public role has no board"
                            (inbound/submit! sys {:type :place/op :actor "scout" :labels []
                                                  :args {:op "unplace" :place {"page" "x"}}}))))))

;; --- the client protocol

(deftest the-arrangement-reaches-a-client
  (let [[state e1] (run (seeded) "hub" :card/add (assoc packing :place {"page" "Grants"}) ["contaminated"])
        id (:seq (first e1))
        answer (workspace/cards-answer state "steward" {})]
    (testing "the answer lists the board first, then each page, its title made safe"
      (is (= [{"id" "board" "kind" "board" "title" {"text" "Board" "outsider" false} "cards" []}
              {"id" (str "page-" (inc id)) "kind" "page" "title" {"text" "Grants" "outsider" true} "cards" [id]
               "owner" "hub"}]
             (get answer "pages"))))
    (testing "a change to the arrangement alone is sent, whole"
      (let [conv (workspace/subscribed {} state "steward")
            [state2] (run state "operator" :place/op {:op "unplace" :place {"id" (str "page-" (inc id))}})
            params (workspace/cards-changed state2 "steward" conv)]
        (is (= [] (get params "cards")))
        (is (= ["board"] (map #(get % "id") (get params "pages"))))
        (is (nil? (workspace/cards-changed state "steward" (workspace/subscribed {} state "steward"))))))
    (testing "a move of a page by a client is the operator's"
      (is (= {:type :place/op :actor "operator" :labels [] :public false
              :args {:op "move" :place {"id" "page-3"} :to 0}}
             (:command (workspace/pages-op-command {"op" "move" "page" "page-3" "to" 0}))))
      (is (= "unplace" (get-in (workspace/pages-op-command {"op" "remove" "page" "page-3"}) [:command :args :op])))
      (is (some? (:error (workspace/pages-op-command {"op" "move" "page" "page-3" "tto" 0}))))
      (is (some? (:error (workspace/pages-op-command {"op" "burn" "page" "page-3"})))))))

;; --- fix round 1

(def gen-statuses (gen/vector (gen/elements [:active :archived]) 3))

(deftest i2-a-page-holds-at-most-one-surface-whatever-is-archived-and-restored
  (check 400
         (prop/for-all [events gen-events
                        steps (gen/vector gen-statuses 1 4)]
           ;; the cards change status between events, as archive and restore do
           (let [pl (folded events)]
             (every? (fn [statuses]
                       (let [cards (reduce (fn [w [id st]] (assoc-in w [id :status] st))
                                           (world) (map vector [1 2 3] statuses))
                             arr (places/arrangement pl cards)
                             pages (rest arr)
                             placed (mapcat :cards pages)]
                         (and (every? #(<= (count (:cards %)) 1) pages)
                              (empty? (filter (set placed) (:cards (first arr)))))))
                     steps)))))

(deftest a-page-is-one-slot
  (let [add (fn [seq card title] {:seq seq :type "place/added" :labels [] :data {:card card :place {:kind "page" :title title}}})
        archived (assoc-in (world) [1 :status] :archived)
        places (folded [(add 10 1 "A") (add 11 2 "A")])
        pages #(map :cards (rest (places/arrangement places %)))]
    (testing "placing a second card replaces the first, which goes back to the board"
      (is (= [[2]] (pages (world))))
      (is (some #{1} (:cards (first (places/arrangement places (world)))))))
    (testing "restoring the replaced card does not bring it back to the page"
      (is (= [[2]] (pages archived)))
      (is (= [[2]] (pages (world)))))
    (testing "a card is on one page: placing it elsewhere empties the page it left"
      (let [moved (folded [(add 10 1 "A") (add 11 2 "B") (add 12 1 "B")])]
        (is (= [11] (map :id (:pages moved))) "A is gone, and B, made first, holds card 1")
        (is (= [[1]] (map :cards (rest (places/arrangement moved (world))))))
        (is (some #{2} (:cards (first (places/arrangement moved (world))))))))
    (testing "an archived card leaves its page hidden, and restoring brings it back while it is the slot's"
      (let [one (folded [(add 10 1 "A")])]
        (is (= ["board"] (map :id (places/arrangement one archived))))
        (is (= ["board" "page-10"] (map :id (places/arrangement one (world)))))))
    (testing "a place with to places the same, since a page has one slot"
      (is (= ["place/added" {:card 2 :place {:kind "page" :page 10}}]
             (places/decide (folded [(add 10 1 "A")]) (world) {:op "place" :card 2 :place {"page" "A"} :to 0}))))
    (testing "a card already on the page changes nothing"
      (is (nil? (places/decide (folded [(add 10 1 "A")]) (world) {:op "place" :card 1 :place {"page" "A"}}))))))

(deftest page-titles-are-folded-and-board-is-reserved
  (let [zw (str (char 0x200B))
        full (str (char 0xFF27) "rants")
        cyr (str "Gr" (char 0x0430) "nts")
        places (folded [{:seq 10 :type "place/added" :labels [] :data {:card 1 :place {:kind "page" :title "Grants"}}}])
        d #(places/decide places (world) {:op "place" :card 2 :place {"page" %}})]
    (testing "a lookalike title finds the page that is there"
      (doseq [t [(str "Gr" zw "ants") full (str "GRANTS" zw) (str "  " zw "grants ")]]
        (is (= ["place/added" {:card 2 :place {:kind "page" :page 10}}] (d t)) (pr-str t))))
    (testing "a title in another script's lookalike letters is refused"
      (is (str/includes? (refusal #(d cyr)) "mix scripts")))
    (testing "Board is relay's own, whatever it is dressed in"
      (doseq [t ["Board" "board" " BOARD " (str "Bo" zw "ard") (str (char 0xFF22) "oard")]]
        (is (str/includes? (refusal #(d t)) "relay's own first page") (pr-str t))))
    (testing "a title with nothing that shows is refused"
      (is (some? (refusal #(d zw)))))
    (testing "folding finds one page whatever the events spell"
      (is (= [10] (map :id (:pages (folded [{:seq 10 :type "place/added" :labels [] :data {:card 1 :place {:kind "page" :title "Grants"}}}
                                            {:seq 11 :type "place/added" :labels [] :data {:card 2 :place {:kind "page" :title full}}}]))))))))

(deftest pages-with-no-live-surface-neither-count-nor-take-a-position
  (let [cards (world)
        add (fn [seq card title] {:seq seq :type "place/added" :labels [] :data {:card card :place {:kind "page" :title title}}})
        archived (assoc-in cards [1 :status] :archived)]
    (testing "twelve archived pages do not block a new one"
      (let [many (folded (for [i (range places/max-pages)] (add (+ 10 i) (+ 20 i) (str "P" i))))
            live (into cards (for [i (range places/max-pages)] [(+ 20 i) {:kind "note" :status :active}]))
            gone (into cards (for [i (range places/max-pages)] [(+ 20 i) {:kind "note" :status :archived}]))]
        (is (some? (places/decide many gone {:op "place" :card 2 :place {"page" "New"}})))
        (is (str/includes? (refusal #(places/decide many live {:op "place" :card 2 :place {"page" "New"}})) "at most"))))
    (testing "move counts only the pages a client is shown"
      ;; pages: H (card 1, archived below), A (2), B (3)
      (let [pl (folded [(add 10 1 "H") (add 11 2 "A") (add 12 3 "B")])
            d #(places/decide pl archived {:op "move" :place {"id" "page-11"} :to %})
            after (fn [to] (when-let [[_ data] (d to)]
                             (let [pl2 (places/fold pl {:seq 20 :type "place/moved" :labels [] :data data})]
                               (map :id (rest (places/arrangement pl2 archived))))))]
        (is (= ["page-11" "page-12"] (map :id (rest (places/arrangement pl archived)))))
        (is (= [12 11] (map #(parse-long (subs % 5)) (after 1))) "A to position 1 goes after B")
        (is (nil? (d 0)) "A is already first among the shown pages")
        (is (= [12 11] (map #(parse-long (subs % 5)) (after 99))) "past the end is last")
        (is (nil? (places/decide pl archived {:op "move" :place {"id" "page-12"} :to 99}))
            "B is already last, so past the end changes nothing")))))

(deftest a-page-title-reaches-a-client-made-safe
  (let [zw (str (char 0x200B))
        title (str "Grants" zw " https://x.example/?q=1")
        [state e1] (run (seeded) "hub" :card/add (assoc packing :place {"page" title}) ["contaminated"])
        shown (get (second (get (workspace/cards-answer state "steward" {}) "pages")) "title")]
    (is (not (str/includes? (get shown "text") zw)) "the hidden character is not sent as it is")
    (is (not (str/includes? (get shown "text") "https://x.example/?q=1")) "the link is broken")
    (is (str/includes? (get shown "text") "Grants"))
    (is (true? (get shown "outsider")))))

(deftest the-cards-tool-says-which-page-a-card-is-on
  (with-relay
    (fn [sys]
      (let [added (tools/call! sys "hub" "card_add" (assoc packing :place {:page "Grants"}) [])
            id (parse-long (second (re-find #"Added card (\d+)" (:ok added))))
            out (:ok (tools/call! sys "hub" "cards" {} []))]
        (is (str/includes? out (str "On the page Grants (page-")))
        (is (str/includes? out (str "Card " id)) "it is the card's own entry")))))

(deftest a-page-says-who-keeps-it
  (testing "the role that owns the page's card is the page's owner, and the board has none"
    (let [[state] (run (seeded) "hub" :card/add (assoc packing :place {"page" "Grants"}))
          [board page] (get (workspace/cards-answer state "steward" {}) "pages")]
      (is (not (contains? board "owner")))
      (is (= "hub" (get page "owner")))))
  (testing "the board never takes the owner of the cards on it"
    (let [[state] (run (seeded) "hub" :card/add packing)
          board (first (get (workspace/cards-answer state "steward" {}) "pages"))]
      (is (not (contains? board "owner")))))
  (testing "a card the operator wrote has no one to tell, and a role that has gone is not named"
    (let [[state] (run (seeded) "operator" :card/add (assoc packing :place {"page" "Mine"}))
          [_ page] (get (workspace/cards-answer state "steward" {}) "pages")]
      (is (not (contains? page "owner"))))
    (let [[state] (run (seeded) "hub" :card/add (assoc packing :place {"page" "Grants"}))
          [gone] (run state "operator" :role/remove {:id "hub"})
          [_ page] (get (workspace/cards-answer gone "steward" {}) "pages")]
      (is (not (contains? page "owner"))))))
