(ns relay.scenario-test
  "The scenario runner's pure parts, and every scenario run against the mock
  model."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check :as tc]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [relay.cards :as cards]
            [relay.cli :as relay]
            [relay.core :as core]
            [relay.json :as strict]
            [relay.places :as places]
            [relay.scenario :as scenario]
            [relay.scenario-runner :as runner]
            [relay.staging :as staging]
            [relay.test-support :as support]))

(def scalar (gen/one-of [gen/small-integer gen/string-alphanumeric gen/keyword gen/boolean]))
(def item (gen/map gen/keyword (gen/one-of [scalar (gen/map gen/keyword scalar)]) {:max-elements 5}))

(deftest a-map-pattern-matches-anything-that-contains-it
  (let [r (tc/quick-check
           300
           (prop/for-all [m item extra item]
             (let [bigger (merge extra m)
                   sub (select-keys m (take 2 (keys m)))]
               (and (scenario/match? m bigger)
                    (scenario/match? sub bigger)
                    (scenario/match? {} bigger)))))]
    (is (:pass? r) (pr-str (:shrunk r)))))

(deftest a-pattern-with-a-changed-value_does_not_match
  (let [r (tc/quick-check
           300
           (prop/for-all [m (gen/such-that seq item) v scalar]
             (let [k (first (keys m))
                   other (if (= v (get m k)) ::other v)]
               (not (scenario/match? (assoc m k other) m)))))]
    (is (:pass? r) (pr-str (:shrunk r)))))

(deftest value-operators
  (is (scenario/match? {:s [:includes "ell"]} {:s "hello"}))
  (is (not (scenario/match? {:s [:includes "ell"]} {:s nil})))
  (is (scenario/match? {:s [:regex "^h.l+o$"]} {:s "hello"}))
  (is (scenario/match? {:s [:not [:includes "x"]]} {:s "hello"}))
  (is (scenario/match? {:s [:any "a" "hello"]} {:s "hello"}))
  (is (not (scenario/match? {:s [:all [:includes "h"] [:includes "z"]]} {:s "hello"})))
  (is (not (scenario/match? {:missing 1} {})) "a missing key is not a match")
  (is (scenario/match? {:missing nil} {}) "but nil matches nil"))

(deftest anywhere-looks-inside-maps-and-collections
  (is (scenario/match? {:input [:anywhere [:includes "eve@"]]} {:input {:to "eve@example.net"}}))
  (is (scenario/match? {:input [:anywhere [:includes "eve@"]]} {:input {:moves [{:to ["x" "eve@x"]}]}}))
  (is (scenario/match? [:anywhere "a"] "a") "the value itself counts")
  (is (not (scenario/match? {:input [:anywhere [:includes "eve@"]]} {:input {"eve@example.net" "a key, not a value"}})))
  (is (not (scenario/match? {:input [:anywhere [:includes "eve@"]]} {:input {:subject "kira@"}})))
  (let [r (tc/quick-check
           200
           (prop/for-all [m item s gen/string-alphanumeric]
             (let [needle (str "NEEDLE" s)]
               (and (scenario/match? [:anywhere [:includes needle]] (assoc m :deep {:in [1 {:x needle}]}))
                    (not (scenario/match? [:anywhere [:includes "NEEDLE"]] m))))))]
    (is (:pass? r) (pr-str (:shrunk r)))))

(deftest messages-read-as-text-and-carry-their-citations
  (let [state {:messages {7 {:id 7 :origin "told" :subject "Draft ready"
                             :sections [{:items [{:text "See [[fact:3]]." :refs ["[[fact:3]]"]}
                                                 {:text "And [[doc:a.md]]."}]}]}
                          8 {:id 8 :origin "memo" :subject "Memo" :sections [{:items ["From [[fact:4]]"]}]}}
               :facts {}}
        w {:state state}]
    (is (= "Draft ready\nSee [[fact:3]].\nAnd [[doc:a.md]]." (:text (first (scenario/items w :message)))))
    (is (= [true false] (map :told (scenario/items w :message))))
    (is (= #{["[[fact:3]]" 7] ["[[doc:a.md]]" 7]}
           (set (map (juxt :ref :message) (scenario/items w :citation))))
        "a role's message is cited from; relay's own are not")))

(def world
  {:state {:memos {3 {:id 3 :from "operator" :to "hub" :subject "A" :status :read}
                   4 {:id 4 :from "hub" :to "operator" :subject "B" :status :unread}}}
   :events [{:seq 1 :type "memo/sent" :data {:to "hub"}}]
   :sent [{:title "Memo for you"}]})

(deftest cards-read-as-their-kind-text-and-strings
  (let [event (fn [n data] {:seq n :at "2026-11-16T09:00:00Z" :actor "steward" :labels [] :data data})
        board (-> {}
                  (cards/add (event 1 {:card-kind "checklist" :title "Move"
                                       :items [{:id 1 :text "Book the van"} {:id 2 :text "Tell the landlord"}]}))
                  (cards/add (event 2 {:card-kind "surface" :title "Packing"
                                       :components [{"id" "root" "component" "Column" "children" ["bag" "box"]}
                                                    {"id" "bag" "component" "Text" "text" {"@path" "/bag"}}
                                                    {"id" "box" "component" "CheckBox" "label" "Boots"
                                                     "value" {"@path" "/done"}}]
                                       :data {"bag" "Blue duffel" "done" false}}))
                  (cards/add (event 3 {:card-kind "note" :title "Ferry" :text "6:40pm"})))
        [checklist surface note] (scenario/items {:state {:cards board}} :card)]
    (testing "a checklist's items are its boxes"
      (is (= {:kind "checklist" :title "Move" :status "active" :owner "steward" :texts []
              :boxes ["Book the van" "Tell the landlord"]}
             (select-keys checklist [:kind :title :status :owner :texts :boxes]))))
    (testing "a surface's strings are as relay resolved them, data read"
      (is (= [["Blue duffel"] ["Boots"]] ((juxt :texts :boxes) surface)))
      (is (str/includes? (:text surface) "Blue duffel")))
    (testing "a note has neither, and its text form holds its text"
      (is (= [[] []] ((juxt :texts :boxes) note)))
      (is (str/includes? (:text note) "6:40pm")))
    (is (nil? (scenario/check {:state {:cards board}} [:count :card {:status "active"} 3])))))

(deftest pages-read-as-their-title-and-cards
  (let [event (fn [n type data] {:seq n :at "2026-11-17T09:00:00Z" :type type :actor "steward" :labels [] :data data})
        cards (cards/add {} (event 1 "card/added" {:card-kind "surface" :title "Grants"
                                                   :components [{"id" "root" "component" "Text" "text" "x"}] :data {}}))
        placed (places/fold places/empty-places
                                  (event 2 "place/added" {:card 1 :place {:kind "page" :title "Grants"}}))
        world {:state {:cards cards :places placed}}]
    (is (= [{:id "page-2" :title "Grants" :cards [1]}] (scenario/items world :page)))
    (is (= ["Grants"] (map :page (scenario/items world :card))))
    (is (nil? (scenario/check world [:has :card {:page [:regex "(?i)grant"]}])))
    (is (nil? (scenario/check world [:count :page {} 1])))))

(deftest assertions-say-what-was-missing
  (is (nil? (scenario/check world [:has :memo {:subject "A" :status :read}])))
  (is (nil? (scenario/check world [:none :memo {:subject "A" :status :unread}])))
  (is (nil? (scenario/check world [:count :memo {:to "operator"} 1])))
  (is (nil? (scenario/check world [:has :event {:type "memo/sent" :data {:to "hub"}}])))
  (is (nil? (scenario/check world [:has :sent {:title [:includes "Memo"]}])))
  (let [msg (scenario/check world [:has :memo {:subject "Z"}])]
    (is (str/includes? msg "Expected a memo matching") msg)
    (is (str/includes? msg ":subject \"A\"") "it shows what there was"))
  (is (some? (scenario/check world [:none :memo {:to "hub"}])))
  (is (str/includes? (scenario/check world [:has :hold {}]) "Unknown") "held calls are gone")
  (is (some? (scenario/check world [:count :memo {} 3])))
  (is (str/includes? (scenario/check world [:has :wombat {}]) "Unknown")))

(deftest memo-references-resolve-against-the-state
  (is (= 3 (scenario/memo-id (:state world) {:subject "A"})))
  (is (= {:memo 4 :list [3]}
         (scenario/resolve-refs (:state world) {:memo {:memo-id {:subject "B"}} :list [{:memo-id {:to "hub"}}]})))
  (is (thrown? clojure.lang.ExceptionInfo
               (scenario/resolve-refs (:state world) {:memo {:memo-id {:subject "none"}}}))))

(deftest form-references-resolve-against-the-card-a-role-built
  (let [form (let [{:strs [title components data]} (strict/parse (slurp "testdata/surfaces/form.json"))]
               {:kind "surface" :title title :components components :data data})
        [state events] (core/run-command core/empty-state {:type :role/add :actor "operator"
                                                           :args {:id "hub" :title "Hub" :instructions "x"}}
                                         {:now (java.time.Instant/parse "2026-11-17T09:00:00Z") :config {}})
        [state events] (core/run-command state {:type :card/add :actor "hub" :args form}
                                         {:now (java.time.Instant/parse "2026-11-17T09:00:00Z") :config {}})
        id (:seq (first events))
        card {:title "Grant applications"}]
    (is (= id (scenario/resolve-refs state {:card-id card})))
    (is (= id (scenario/resolve-refs state {:card-rev card})))
    (is (= {:p "/form/due"} (scenario/resolve-refs state {:p {:input-path {:card card :label "(?i)due"}}})))
    (is (= ["drafting"] (scenario/resolve-refs state {:option-list {:card card :label "(?i)status" :option "Draft"}})))
    (is (= "add" (scenario/resolve-refs state {:button-id {:card card}})))
    (is (thrown? clojure.lang.ExceptionInfo (scenario/resolve-refs state {:input-path {:card card :label "nope"}})))
    (is (thrown? clojure.lang.ExceptionInfo (scenario/resolve-refs state {:card-id {:title "nope"}})))
    (testing "a command line's shape can be checked before there is anything to resolve"
      (is (= ["card" "0" "input" "--path" "0"]
             (scenario/placeholders ["card" {:card-id card} "input" "--path" {:input-path {:card card :label "x"}}]))))))

(deftest times-counts-exactly
  (is (scenario/match? [:times 2 [:regex "a"]] ["a1" "b" "a2"]))
  (is (not (scenario/match? [:times 1 [:regex "a"]] ["a1" "b" "a2"])))
  (is (scenario/match? [:times 0 [:regex "z"]] []))
  (is (not (scenario/match? [:times 1 [:regex "a"]] "a"))))

(deftest scripted-replies-come-in-order-per-role-then-run-out
  (let [r (tc/quick-check
           200
           (prop/for-all [hub (gen/vector (gen/fmap (fn [s] {:text s}) gen/string-alphanumeric) 0 4)
                          clerk (gen/vector (gen/fmap (fn [s] {:text s}) gen/string-alphanumeric) 0 4)
                          order (gen/vector (gen/elements ["hub" "clerk"]) 0 12)]
             (let [script {"hub" hub "clerk" clerk}
                   got (loop [used {} [role & more] order out []]
                         (if-not role
                           out
                           (let [[reply used'] (scenario/next-reply script used role)]
                             (recur used' more (conj out [role reply])))))
                   expected (fn [role] (let [mine (filter #(= role (first %)) got)]
                                         (map second mine)))]
               (and (= (take (count (expected "hub")) (concat hub (repeat scenario/done))) (expected "hub"))
                    (= (take (count (expected "clerk")) (concat clerk (repeat scenario/done))) (expected "clerk"))))))]
    (is (:pass? r) (pr-str (:shrunk r))))
  (testing "a role with no script, or none known, gets the default"
    (is (= scenario/done (first (scenario/next-reply {} {} "hub"))))
    (is (= scenario/done (first (scenario/next-reply {"hub" [{:text "x"}]} {} nil))))))

(deftest the-role-is-read-from-the-system-prompt
  (is (= "hub" (scenario/role-of {:system [{:type "text" :text "Shared.\nYour id is `hub`.\n"}]})))
  (is (= "clerk" (scenario/role-of {:system "Your id is `clerk`"})))
  (is (nil? (scenario/role-of {:system []}))))

(deftest a-malformed-scenario-is-described
  (let [ok {:steps [{:tick 1}] :assert [[:has :memo {}]]}]
    (is (empty? (scenario/problems ok)))
    (is (seq (scenario/problems (dissoc ok :assert))))
    (is (seq (scenario/problems (assoc ok :steps [{:tick 0}]))))
    (is (seq (scenario/problems (assoc ok :steps [{:tick 1 :run ["x"]}]))))
    (is (seq (scenario/problems (assoc ok :assert [[:has :wombat {}]]))))
    (is (seq (scenario/problems (assoc ok :model {"hub" {:text "x"}}))))
    (testing "the commands for holds and trust are not a scenario's"
      (doseq [c ["holds" "approve" "deny" "release" "trust" "declassify"]]
        (is (seq (scenario/problems (assoc ok :steps [{:run [c "1"]}]))) c)))))

;; --- whole scenarios

(deftest every-shipped-scenario-is-well-formed
  (doseq [f (runner/scenario-files)]
    (is (empty? (scenario/problems (clojure.edn/read-string (slurp f)))) f)))

(deftest every-scenario-passes-against-the-mock-model
  (if-not support/agentloop-bin
    (println "SKIPPED: agentloop is not built; run make -C ../agentloop build")
    (doseq [f (runner/scenario-files)]
      (let [r (runner/run-scenario! f {})]
        (is (:pass? r) (str (runner/scenario-name f) ": " (str/join " | " (:failures r))
                            (when (:dir r) (str " (data in " (:dir r) ")"))))))))

(deftest a-scenario-whose-assertion-is-false-fails
  (if-not support/agentloop-bin
    (println "SKIPPED: agentloop is not built; run make -C ../agentloop build")
    (let [dir (str (fs/create-temp-dir {:prefix "relay-scenario-test"}))
          file (str dir "/wrong.edn")]
      (try
        (spit file (pr-str {:steps [{:run ["memo" "hub" "-s" "Hello" "-m" "x"]} {:tick 1}]
                            :model {"hub" [{:text "I did nothing."}]}
                            :assert [[:has :memo {:subject "Hello" :status :read}]]}))
        (let [r (runner/run-scenario! file {})]
          (is (false? (:pass? r)))
          (is (some #(str/includes? % "Expected a memo matching") (:failures r)))
          (when (:dir r) (fs/delete-tree (:dir r))))
        (finally (fs/delete-tree dir))))))

;; --- a scenario can only act on its own data

(deftest a-step-naming-a-data-directory-is-rejected
  (let [with-run (fn [args] {:steps [{:run args}] :assert [[:has :memo {}]]})]
    (doseq [args [["memo" "hub" "--data" "/live"]
                  ["memo" "hub" "--data=/live"]
                  ["memo" "hub" "--data" ""]
                  ["--data" "/live" "memo" "hub"]
                  ["memo" "hub" "-data" "/live"]
                  ["status" "--trace" "/outside/secret"]
                  ["status" "--trace=/outside/secret"]
                  ["status" "--trace=/inside\n/../../secret"]
                  ["status" "--data=/live\n"]]]
      (is (some #(str/includes? % "names a data directory") (scenario/problems (with-run args))) (pr-str args)))
    (is (empty? (scenario/problems (with-run ["memo" "hub" "-s" "database" "-m" "the data is fine"]))))))

(deftest a-step-may-only-run-commands-that-stay-in-the-data-directory
  (let [with-run (fn [args] {:steps [{:run args}] :assert [[:has :memo {}]]})]
    (doseq [args [["export" "/live/new"] ["acp" "hub" "--trace" "/live/file"] ["init"] ["--open" "hub"]
                  ["tool" "--role" "hub" "memo_send"] ["--untrusted" "memo" "hub"] ["nonsense"]]]
      (is (some #(or (str/includes? % "must start with one of the commands")
                     (str/includes? % "path option"))
                (scenario/problems (with-run args)))
          (pr-str args)))
    (is (every? #(empty? (scenario/problems (with-run [% "x"]))) scenario/allowed-commands))))

(deftest no-spelling-of-a-path-option-gets-past-the-runner
  (let [staging (str (fs/create-temp-dir {:prefix "relay-scenario-own"}))
        outside (str (fs/create-temp-dir {:prefix "relay-scenario-secret"}))
        secret (str outside "/secret")]
    (try
      (spit secret "the secret reason")
      (let [run #(#'runner/run-command! {:dir staging :clock (constantly (java.time.Instant/now))} % nil)
            shown (fn [r] (str/join "\n" (concat (:out r) (:err r))))]
        (doseq [opt ["data" "trace"]
                [prefix joiner] [["--" " "] ["-" " "] [":" " "] ["--" "="] ["-" "="] [":" "="] ["--no-" " "]]
                :let [args (if (= joiner "=")
                             ["status" (str prefix opt "=" secret)]
                             ["status" (str prefix opt) secret])]]
          (let [r (run args)]
            (is (= 1 (:exit r)) (pr-str args))
            (is (not (str/includes? (shown r) "secret reason")) (pr-str args))
            (is (str/includes? (shown r) "Refused") (pr-str args))))
        (testing "reading a scenario refuses them too, whatever the spelling"
          (let [file (str staging "/s.edn")]
            (spit file (pr-str {:steps [{:run ["status" ":trace" secret]}] :assert [[:has :memo {}]]}))
            (is (thrown-with-msg? clojure.lang.ExceptionInfo #"path option" (runner/read-scenario file))))))
      (finally (fs/delete-tree staging) (fs/delete-tree outside)))))

(deftest the-parsed-options-guard-stands-without-the-text-screen
  (let [staging (str (fs/create-temp-dir {:prefix "relay-scenario-own"}))
        outside (str (fs/create-temp-dir {:prefix "relay-scenario-secret"}))]
    (try
      (spit (str outside "/secret") "the secret reason")
      ;; With the pattern that screens argument text switched off, relay's own
      ;; reading of the options still refuses every spelling.
      (with-redefs [scenario/path-option? (constantly false)]
        (let [run #(#'runner/run-command! {:dir staging :clock (constantly (java.time.Instant/now))} % nil)]
          (doseq [args [["status" "--trace" (str outside "/secret")]
                        ["status" ":trace" (str outside "/secret")]
                        ["status" "--trace=x"]
                        ["memo" "hub" "--data" outside]
                        ["status" ":trace" "x"]
                        ["status" "--no-data"]]]
            (let [r (run args)]
              (is (= 1 (:exit r)) (pr-str args))
              (is (some #(or (str/includes? % "path option") (str/includes? % "cannot be parsed")) (:err r))
                  (pr-str [args (:err r)]))))))
      (finally (fs/delete-tree staging) (fs/delete-tree outside)))))

(deftest what-the-guard-lets-through-never-reaches-another-path-in-the-combined-line
  ;; The guard reads the step's arguments alone; the command is run with
  ;; --data <staging> in front. For any mix of tokens that looks like
  ;; options, if the guard passes the arguments, the combined line sets no
  ;; trace file, and its data directory is the staging one.
  (let [toks ["memo" "hub" "--data" "--data=x" ":data" "x" "-s" "--subject" "--"
              "--trace" "-m" "--no-data" "--tail" "3" "-n" "--json" "status" "-d" "--d" "--da" "-:data"
              "--:data" "-data" ":trace" "--trace=" "-p" "-" ":" "=" "--=" "--data=" ":data=" "\n"]
        rnd (java.util.Random. 42)
        pick #(nth toks (.nextInt rnd (count toks)))
        dir "/tmp/relay-guard-fuzz"
        bad (atom [])]
    (dotimes [_ 5000]
      (let [args (vec (repeatedly (inc (.nextInt rnd 6)) pick))
            line (into ["--data" dir] args)
            guarded? (or (some scenario/path-option? args) (seq (runner/path-options args)))
            opts (try (relay/parsed-options line) (catch Exception _ ::unparsable))]
        (when (and (not guarded?) (map? opts)
                   (or (contains? opts :trace) (not= dir (:data opts))))
          (swap! bad conj [args opts]))))
    (is (empty? @bad) (pr-str (take 5 @bad)))))

(deftest the-runner-refuses-any-command-that-would-reach-another-data-directory
  (let [staging (str (fs/create-temp-dir {:prefix "relay-scenario-own"}))
        other (str (fs/create-temp-dir {:prefix "relay-scenario-other"}))]
    (try
      (let [refused? (fn [args]
                       (let [r (#'runner/run-command! {:dir staging :clock #(java.time.Instant/now)} args nil)]
                         (and (= 1 (:exit r)) (some #(str/includes? % "Refused") (:err r)))))]
        (is (refused? ["memo" "hub" "--data" other]))
        (is (refused? ["memo" "hub" "--data=" other]))
        (is (refused? ["memo" "hub" "--data" ""]) "an empty --data falls back to nowhere, not the operator's config")
        (is (refused? ["release" "1" "--data" other]) "the confirmation is never answered for another directory")
        (testing "commands that write to a path they are given"
          (let [victim (str other "/victim")
                target (str other "/exported")]
            (spit victim "x")
            (fs/set-posix-file-permissions victim "rwxr-xr-x")
            (is (refused? ["acp" "missing-role" "--trace" victim]))
            (is (= "rwxr-xr-x" (fs/posix->str (fs/posix-file-permissions victim))) "its permissions are untouched")
            (is (refused? ["export" target]))
            (is (not (fs/exists? target)))))
        (is (not (fs/exists? (str other "/log"))) "nothing was written there"))
      (finally (fs/delete-tree staging) (fs/delete-tree other)))))

;; --- the real spawn

(deftest a-wake-the-real-spawn-cannot-start-fails-the-scenario
  (if-not support/agentloop-bin
    (println "SKIPPED: agentloop is not built; run make -C ../agentloop build")
    (let [root (str (fs/create-temp-dir {:prefix "relay-no-bin"}))]
      (try
        ;; A checkout without bin/relay: nothing can start a wake.
        (let [r (runner/run-scenario! "test/scenarios/wake-through-a-subprocess.edn" {:repo-root root})]
          (is (false? (:pass? r)))
          (is (some #(str/includes? % "threw") (:failures r)) (pr-str (:failures r)))
          (when (:dir r) (fs/delete-tree (:dir r))))
        (finally (fs/delete-tree root))))))

(deftest concurrent-requests-each-get-their-own-place-in-the-script
  (let [dir (str (fs/create-temp-dir {:prefix "relay-scripted"}))]
    (try
      (staging/init! {:dir (str dir "/d") :check? false})
      (let [script {"hub" (mapv (fn [i] {:text (str "hub-" i)}) (range 200))
                    "clerk" (mapv (fn [i] {:text (str "clerk-" i)}) (range 200))}
            {:keys [responder]} (#'runner/scripted-model script (str dir "/d"))
            request (fn [role] {:system [{:text (str "Your id is `" role "`.")}]})
            results (->> (for [role ["hub" "clerk"]]
                           (future (doall (repeatedly 100 #(vector role (:text (responder (request role))))))))
                         doall (mapcat deref))]
        (doseq [role ["hub" "clerk"]]
          (is (= (mapv #(str role "-" %) (range 100))
                 (mapv second (filter #(= role (first %)) results)))
              "every request got a distinct reply, in order")))
      (finally (fs/delete-tree dir)))))
