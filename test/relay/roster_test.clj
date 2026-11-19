(ns relay.roster-test
  "The roster and its wire form: an example, and properties over states
  made by core-test's model of relay, conversations and turns included."
  (:require [cheshire.core :as json]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [relay.core :as core]
            [relay.core-test :as ct]
            [relay.roster :as roster]))

(defn- seeded []
  (-> (ct/world)
      (ct/run "operator" :role/add {:id "hub" :title "Hub" :instructions "c"})
      (ct/run "operator" :role/add {:id "clerk" :title "Clerk" :instructions "c"})))

(deftest the-roster-says-what-each-role-is-doing
  (let [w (-> (seeded)
              (ct/run "operator" :memo/send {:to "hub" :subject "s" :body "b"})
              (ct/run "dispatcher" :wake/start {:role "hub" :dispatched true})
              (ct/run "operator" :wake/start {:role "clerk" :chat true}))
        chat (:id (core/open-conversation (:state w) "clerk"))
        opened (:now w)
        w (-> w (ct/advance 60)
              (ct/run "operator" :conversation/turn-start {:wake chat :session "sess-1"})
              (ct/advance 60))
        later (:now w)
        w (ct/run w "dispatcher" :conversation/turn-end {:wake chat :stop-reason "end_turn"})
        [hub clerk :as r] (roster/roster (:state w) ct/cfg (:now w))]
    (is (= ["hub" "clerk"] (map :id r)) "the main role first, then relay roles order")
    (is (= {:id "hub" :title "Hub" :labels [] :main? true :reach :house :working? true :conversation nil} hub))
    (is (= {:id "clerk" :title "Clerk" :labels [] :main? false :reach :house :working? false
            :conversation {:wake chat :session "sess-1" :opened-at opened :last-activity later
                           :turn :idle :turns 1 :unread? true}}
           clerk))
    (testing "seen through the last turn, it is read"
      (let [w (ct/run w "operator" :conversation/seen {:wake chat :turn 1})]
        (is (false? (get-in (roster/roster (:state w) ct/cfg (:now w)) [1 :conversation :unread?])))))
    (testing "the wire form is what _relay/roles sends"
      (is (= {"roles" [{"id" "hub" "title" "Hub" "labels" [] "main" true "reach" "house" "working" true "conversation" nil}
                       {"id" "clerk" "title" "Clerk" "labels" [] "main" false "reach" "house" "working" false
                        "conversation" {"sessionId" "sess-1" "openedAt" (str opened)
                                        "lastActivity" (str later) "turn" "idle" "turns" 1
                                        "unread" true}}]}
             (roster/wire r))))
    (testing "before its first turn a conversation has no session"
      (let [w (ct/run (seeded) "operator" :wake/start {:role "hub" :chat true})]
        (is (= {"sessionId" nil "turn" "idle" "turns" 0 "unread" false}
               (select-keys (get-in (roster/wire (roster/roster (:state w) ct/cfg (:now w))) ["roles" 0 "conversation"])
                            ["sessionId" "turn" "turns" "unread"])))))))

(deftest the-main-role-comes-first-and-each-role-says-its-reach
  (let [cfg (assoc-in ct/cfg [:tools "web"] {:protocol :external :command ["web"] :class :egress :labels ["contaminated"]})
        cfg (-> cfg
                (assoc-in [:grants "scout" :public] true)
                (assoc-in [:grants "scout" :tools] ["web"])
                (assoc-in [:grants "runner" :public] true))
        w (-> (seeded)
              (ct/run "operator" :role/add {:id "scout" :title "Scout" :instructions "c"})
              (ct/run "operator" :role/add {:id "runner" :title "Runner" :instructions "c"}))
        r (roster/roster (:state w) cfg (:now w))]
    (is (= "hub" (:id (first r))) "the main role leads, whatever relay roles order says")
    (is (= [true] (keep #(when (:main? %) true) r)) "exactly one main role")
    (is (= {"hub" :house "clerk" :house "scout" :web "runner" :public}
           (into {} (map (juxt :id :reach)) r)))))

(deftest a-role-s-labels-are-those-of-its-id-and-title
  (let [as (fn [state actor labels type args]
             (first (core/run-command state {:type type :actor actor :labels labels :args args}
                                      {:now ct/t0 :config ct/cfg})))
        s (-> (:state (seeded))
              (as "hub" ["private"] :role/add {:id "scout" :title "Scout" :instructions "c"})
              (as "operator" [] :role/update {:id "scout" :title "Scout of the web"}))
        s' (as s "hub" ["contaminated"] :role/update {:id "scout" :instructions "Read pages."})
        scout #(first (filter (fn [e] (= "scout" (:id e))) (roster/roster % ct/cfg ct/t0)))]
    (is (= ["private"] (:labels (scout s))) "hub's session wrote its id")
    (is (= (:labels (scout s)) (:labels (scout s'))) "its instructions are not shown")))

;; --- properties over reachable states

(def gen-world
  (gen/fmap (fn [steps]
              (reduce (fn [w s] (#'ct/step (dissoc w :problem) s)) (seeded) steps))
            (gen/vector ct/gen-step 1 60)))

(defn- event-max
  "The highest :turn of the events of this type for the wake, or 0."
  [events type wake]
  (reduce max 0 (keep #(when (and (= type (:type %)) (= wake (get-in % [:data :wake])))
                         (get-in % [:data :turn]))
                      events)))

(defspec the-roster-is-total-and-follows-the-log 300
  (prop/for-all [w gen-world]
    (let [s (:state w)
          r (roster/roster s ct/cfg (:now w))]
      (and
       ;; Every active role once: the main role first, the rest in relay
       ;; roles order.
       (let [ids (core/active-role-ids s)
             main (filterv #{"hub"} ids)]
         (= (into main (remove #{"hub"} ids)) (mapv :id r)))
       (every? (fn [{:keys [id working? conversation] :as e}]
                 (let [chat (core/open-conversation s id)]
                   (and (= #{:id :title :labels :main? :reach :working? :conversation} (set (keys e)))
                        ;; Busy iff a wake works or a turn runs, in any of its conversations.
                        (= (core/busy? s id) (boolean (or working? (some core/in-turn? (core/open-conversations s id)))))
                        (= working? (some? (core/working-wake s id)))
                        ;; A conversation is shown iff one is open.
                        (= (some? conversation) (some? chat))
                        (or (nil? conversation)
                            (let [{:keys [wake turns unread? turn opened-at last-activity]} conversation
                                  events (:events w)]
                              (and (= wake (:id chat))
                                   (#{:idle :running} turn)
                                   (= turns (event-max events "conversation/turn-started" wake))
                                   ;; Unread iff a turn ended after the last one seen.
                                   (= unread? (> (event-max events "conversation/turn-ended" wake)
                                                 (event-max events "conversation/seen" wake)))
                                   (not (.isBefore ^java.time.Instant last-activity opened-at))))))))
               r)
       ;; The wire form survives JSON as it is.
       (let [wire (roster/wire r)]
         (= wire (json/parse-string (json/generate-string wire))))))))
