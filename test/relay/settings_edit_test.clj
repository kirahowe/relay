(ns relay.settings-edit-test
  "Editing relay.edn's text for /setup (relay.settings-edit): it changes the
  Apple sources and nothing else, keeps Kira's comments, and is steady when
  repeated. Files come from relay init's own output with random roles and
  sources, and from hand-written shapes."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check :as tc]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [relay.settings-edit :as e]
            [relay.setup :as setup]))

(defn- check [n property]
  (let [result (tc/quick-check n property)]
    (is (:pass? result) (pr-str (select-keys result [:seed :shrunk :fail])))))

(def ^:private rendered
  (setup/render {:timezone "UTC"
                 :harnesses {:agentloop {:provider "anthropic" :model "m" :effort "low" :api-key-command ["k"]}}
                 :messages {:channels {} :routes []} :client ["relay-tui"]}
                "/tmp/webtool.json"))

(def ^:private example (slurp "setup/relay.example.edn"))

;; --- generators

(def ^:private word (gen/fmap #(apply str %) (gen/vector gen/char-alpha 1 8)))
(def ^:private title (gen/fmap #(apply str %) (gen/vector (gen/elements (seq "abc DEF-é\"\\;#")) 1 10)))
(def ^:private role (gen/fmap #(str "r-" %) word))

(def ^:private other-source
  (gen/let [n word r role m (gen/choose 1 90)]
    [(str "other-" n) (str "{:kind :ics :url \"https://example.org/" n ".ics\" :every-minutes " m " :to " (pr-str r) "}")]))

(def ^:private comment-line
  (gen/fmap #(str ";; " %) (gen/vector gen/char-alpha 0 12)))

(defn- cl [cs] (apply str cs))

(defn- edn-str [t] (pr-str t))

(def ^:private apple-source
  "An Apple source as text, laid out one of three ways, with extra keys."
  (gen/let [kind (gen/elements [:calendar :reminders])
            ts (gen/vector title 1 3)
            r role
            extra (gen/elements ["" " :every-minutes 7" " :timeout-seconds 30"])
            layout (gen/elements [:one :two :three])
            cs (gen/vector comment-line 3 3)]
    [kind (let [t (if (= kind :calendar) :calendars :lists)
                k (if (= kind :calendar) :apple-calendar :apple-reminders)
                titles (str "[" (str/join " " (map pr-str ts)) "]")]
            (case layout
              :one (str "{:kind " k " " t " " titles " :to " (pr-str r) extra "}")
              :two (str "{:kind " k "\n" "              " t " " titles "\n              :to " (pr-str r) extra "}")
              ;; titles one to a line, with comments between them
              :three (str "{:kind " k "\n              " t " [\n               " (first cs) "\n               "
                          (str/join (str "\n               " (second cs) "\n               ") (map edn-str ts))
                          "\n               " (nth cs 2) "\n              ]\n              :to " (pr-str r) extra "}")))]))

(def ^:private ingest-entries
  "Entries of an :ingest map as lines: other sources, at most one Apple
  source of each kind, and comment lines between them."
  (gen/let [others (gen/vector-distinct-by first other-source {:min-elements 0 :max-elements 3})
            apples (gen/vector apple-source 0 2)
            comments (gen/vector comment-line 0 3)]
    (let [apples (vals (into {} apples))
          names (cycle ["mac-a" "mac-b"])
          entries (concat (map (fn [[n s]] (str "\"" n "\" " s)) others)
                          (map (fn [nm s] (str "\"" nm "\" " s)) names apples))]
      (vec (concat (take 1 comments) entries (drop 1 comments))))))

(def ^:private config-text
  "relay.edn text, in one of its real shapes, with random sources."
  (gen/let [base (gen/elements [:rendered :example :small])
            lines ingest-entries]
    (let [entries (str/join "\n  " lines)]
      (case base
        :small (str ";; mine\n{:timezone \"UTC\"\n ;; keep this\n :dead-letter-handler \"r\"\n :ingest {\n  " entries "\n  }\n :max-attempts 3}\n")
        ;; The shipped files have the ingest block commented out: put real
        ;; entries after those comments, before the closing brace.
        :rendered (str/replace-first rendered #"(?s)(:ingest\n \{\n.*?)(\n  \})"
                                     (fn [[_ a b]] (str a "\n  " entries b)))
        :example (str ";; example\n{:timezone \"UTC\"\n :ingest\n {;; first\n  " entries "\n  }\n :max-attempts 3}\n")))))

(def ^:private want
  (gen/let [cal (gen/one-of [(gen/return nil)
                             (gen/let [ts (gen/one-of [(gen/return nil) (gen/vector title 1 3)]) r role] {:calendars ts :to r})])
            rem (gen/one-of [(gen/return nil)
                             (gen/let [ts (gen/vector title 1 3) r role] {:lists ts :to r})])]
    (cond-> {} cal (assoc :calendar (cond-> cal (nil? (:calendars cal)) (dissoc :calendars)))
            rem (assoc :reminders rem))))

;; --- properties

(defn- data [text] (edn/read-string text))

(defn- without-apple
  "The settings with every Apple source gone from :ingest, and an
  :ingest left empty gone too."
  [m]
  (let [ing (into {} (remove (fn [[_ s]] (#{:apple-calendar :apple-reminders} (:kind s))) (:ingest m)))]
    (if (seq ing) (assoc m :ingest ing) (dissoc m :ingest))))

(defn- comment-lines [text] (set (filter #(str/starts-with? % ";;") (map str/trim (str/split-lines text)))))

(defn- shape
  "Titles as sets: an edit keeps the survivors where they were and adds
  new ones at the end."
  [w]
  (-> w
      (update :calendar #(when % (-> (select-keys % [:calendars :to]) (update :calendars (fn [x] (some-> x set))))))
      (update :reminders #(when % (-> (select-keys % [:lists :to]) (update :lists set))))))

(defn- seen [text]
  (let [{:keys [ok]} (e/inspect text)]
    (cond-> {}
      (:calendar ok) (assoc :calendar (select-keys (:calendar ok) [:calendars :to]))
      (:reminders ok) (assoc :reminders (select-keys (:reminders ok) [:lists :to])))))

(deftest the-edit-makes-the-apple-sources-what-was-asked-and-nothing-else
  (check 300
         (prop/for-all [text config-text w want]
           (let [new (e/edit text w)]
             (and (= (shape (merge {:calendar nil :reminders nil} w)) (shape (merge {:calendar nil :reminders nil} (seen new))))
                  ;; I5: everything else is the same data
                  (= (without-apple (data text)) (without-apple (data new))))))))

(deftest the-edit-keeps-every-comment-line-including-those-inside-title-vectors
  ;; Removing a whole source may drop the comments inside it, and the
  ;; review shows them as removed lines. So here every source present is
  ;; kept, with other titles and another role, and each comment stays.
  (check 300
         (prop/for-all [text config-text w want]
           (let [keep-all (merge (seen text) w)
                 old (comment-lines text)
                 ;; Asking for every calendar takes the :calendars key out,
                 ;; and the review shows what it held as removed lines.
                 drops-key? (and (:calendar w) (nil? (:calendars (:calendar w)))
                                 (:calendars (:calendar (seen text))))]
             (or drops-key?
                 (every? (comment-lines (e/edit text keep-all)) old))))))

(deftest comments-inside-a-title-vector-survive-a-change-of-titles
  (let [t "{:ingest {\"m\" {:kind :apple-reminders\n  :lists [;; first\n    \"A\" ;; a\n    ;; between\n    \"B\"\n    ;; last\n   ]\n  :to \"s\"}}}"
        new (e/edit t {:reminders {:lists ["B" "C"] :to "s"}})]
    (is (= ["B" "C"] (get-in (data new) [:ingest "m" :lists])))
    (doseq [c [";; first" ";; a" ";; between" ";; last"]]
      (is (str/includes? new c) c))))

(deftest repeating-the-edit-changes-nothing
  (check 300
         (prop/for-all [text config-text w want]
           (let [once (e/edit text w)]
             (= once (e/edit once w))))))

(deftest the-edit-leaves-the-text-alone-when-nothing-is-asked-and-nothing-is-there
  (check 100
         (prop/for-all [text config-text]
           (let [{:keys [ok]} (e/inspect text)]
             (or (some some? (vals ok))
                 (= text (e/edit text {})))))))

(deftest turning-off-removes-the-apple-sources-and-no-other
  (check 200
         (prop/for-all [text config-text]
           (let [new (e/edit text {})]
             (and (= (without-apple (data text)) (without-apple (data new)))
                  (= {:calendar nil :reminders nil} (:ok (e/inspect new))))))))

;; --- shapes

(defn- subsequence? [xs ys]
  (loop [xs (seq xs) ys (seq ys)]
    (cond (nil? xs) true
          (nil? ys) false
          (= (first xs) (first ys)) (recur (next xs) (next ys))
          :else (recur xs (next ys)))))

(deftest the-shipped-files-take-an-edit-and-keep-their-text
  (doseq [t [rendered example]]
    (let [new (e/edit t {:calendar {:to "steward"} :reminders {:lists ["Personal"] :to "steward"}})]
      (is (= "steward" (get-in (data new) [:ingest "mac-calendar" :to])))
      (is (= ["Personal"] (get-in (data new) [:ingest "mac-reminders" :lists])))
      ;; every old line is still there, in order
      ;; Only the line that held the file's closing brace may change.
      (is (subsequence? (butlast (str/split-lines t)) (str/split-lines new))))))

(deftest an-existing-source-keeps-its-name-and-its-other-keys
  (let [t "{:ingest {\"mine\" {:kind :apple-calendar :calendars [\"Home\"] :to \"steward\" :every-minutes 5 :bin \"~/bin/ek\"}}}"
        new (e/edit t {:calendar {:to "other"}})]
    (is (= {"mine" {:kind :apple-calendar :to "other" :every-minutes 5 :bin "~/bin/ek"}} (:ingest (data new))))))

(deftest a-name-that-is-taken-is-not-reused
  (let [t "{:ingest {\"mac-calendar\" {:kind :ics :url \"https://example.org/a.ics\" :to \"s\"}}}"
        new (e/edit t {:calendar {:to "s"}})]
    (is (= #{"mac-calendar" "mac-calendar-2"} (set (keys (:ingest (data new))))))))

(deftest an-edit-needs-no-ingest-in-the-file
  (let [new (e/edit "{:a 1}\n" {:reminders {:lists ["L"] :to "s"}})]
    (is (= {:a 1 :ingest {"mac-reminders" {:kind :apple-reminders :lists ["L"] :to "s"}}} (data new)))))

(deftest a-file-the-editor-cannot-edit-safely-is-said-so-and-never-changed
  (doseq [[text why] [["{:ingest {\"a\" {:kind :apple-calendar :to \"s\"} \"b\" {:kind :apple-calendar :to \"s\"}}}" #"more than one calendar"]
                      ["{:ingest {\"a\" {:kind :apple-reminders :lists [\"x\"] :to \"s\"} \"b\" {:kind :apple-reminders :lists [\"y\"] :to \"s\"}}}" #"more than one reminders"]
                      ["{:ingest some-var}" #"not written as a plain map"]
                      ["{:ingest {#_ \"x\" \"a\" {:kind :ics}}}" #"#_"]
                      ["{:ingest {\"a\" {:kind :apple-calendar :to \"s\" #_ :x}}}" #"can't edit"]
                      ["{:ingest {:a {}}}" #"not a string"]
                      ["[1 2]" #"can't read relay.edn as a map"]
                      ["{:a" #"can't read relay.edn as a map"]]]
    (let [{:keys [unsafe]} (e/inspect text)]
      (is (and unsafe (re-find why unsafe)) (pr-str [text unsafe]))
      (is (thrown? clojure.lang.ExceptionInfo (e/edit text {:calendar {:to "s"}}))))))

(deftest removing-an-entry-keeps-the-lines-around-it
  (let [t "{:ingest {\n  ;; before\n  \"mac\" {:kind :apple-calendar :to \"s\"}\n  ;; after\n  \"o\" {:kind :ics :url \"https://e.org/x.ics\" :to \"s\"}}}"
        new (e/edit t {})]
    (is (= "{:ingest {\n  ;; before\n  ;; after\n  \"o\" {:kind :ics :url \"https://e.org/x.ics\" :to \"s\"}}}" new))))

;; --- layout a person reviews (Kira, 2026-11-26: a long source on one
;; line, and a changed closing line, were hard to read in the review)

(defn- changed [old new]
  (let [o (set (str/split-lines old)) n (set (str/split-lines new))]
    {:removed (remove n (str/split-lines old)) :added (remove o (str/split-lines new))}))

(def ^:private many-lists (mapv #(str "List number " %) (range 12)))

(deftest a-long-new-source-is-written-a-title-to-a-line
  (let [new (e/edit rendered {:reminders {:lists many-lists :to "steward"}})
        lines (:added (changed rendered new))]
    (is (= many-lists (get-in (edn/read-string new) [:ingest "mac-reminders" :lists])))
    (is (every? #(<= (count %) 100) lines) (str/join "\n" lines))
    (is (= (count many-lists) (count (filter #(re-find #"\"List number" %) lines))) "one title to a line")))

(deftest a-new-ingest-section-only-adds-lines
  (let [text "{:format 1\n :timezone \"UTC\"\n :harnesses {:a {:api-key-command [\"k\"]}}}\n"
        new (e/edit text {:reminders {:lists many-lists :to "steward"}})]
    (is (empty? (:removed (changed text new))) new)
    (is (= many-lists (get-in (edn/read-string new) [:ingest "mac-reminders" :lists])))
    (is (= {:a {:api-key-command ["k"]}} (:harnesses (edn/read-string new))))))

(deftest an-empty-ingest-gets-a-source-to-a-line
  (let [text "{:format 1\n :ingest {}\n :timezone \"UTC\"}\n"
        new (e/edit text {:calendar {:to "steward"} :reminders {:lists ["A"] :to "steward"}})]
    (is (re-find #"(?m)^\s+\"mac-calendar\" \{" new) new)
    (is (re-find #"(?m)^\s+\"mac-reminders\" \{" new) new)))

(deftest turning-off-the-only-sources-leaves-an-empty-ingest-on-one-line
  ;; relay#490: Turn off left ":ingest {" and a lone "}", and the review
  ;; showed the "}" as an added line.
  (let [text "{:format 1\n :ingest {}\n :timezone \"UTC\"}\n"
        on (e/edit text {:calendar {:to "steward"} :reminders {:lists ["A"] :to "steward"}})
        off (e/edit on {})]
    (is (= text off) off)
    (is (= [" :ingest {}"] (:added (changed on off))) off)))

(deftest a-comment-keeps-an-emptied-ingest-open
  (let [text "{:format 1\n :ingest {;; sources go here\n          \"mac-calendar\" {:kind :apple-calendar :to \"steward\"}}\n :timezone \"UTC\"}\n"
        off (e/edit text {})]
    (is (str/includes? off ";; sources go here") off)
    (is (= {} (:ingest (edn/read-string off))))))
