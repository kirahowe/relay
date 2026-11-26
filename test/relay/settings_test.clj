(ns relay.settings-test
  "/setup (relay.settings and its shell relay.settings-run): the screens,
  the change it makes to relay.edn, and that nothing is written without a
  review of the file as it still is. EventKit is a stand-in throughout; the
  files are real, in a temporary directory."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [relay.config :as config]
            [relay.settings :as settings]
            [relay.settings-run :as run]
            [relay.setup :as setup]))

(def ^:private roles
  [{:id "steward" :title "Steward" :labels [] :public? false}
   {:id "scout" :title "Scout" :labels [] :public? true}
   {:id "notes" :title "Notes‮" :labels [] :public? false}])

(def ^:private rendered
  (setup/render {:timezone "UTC"
                 :harnesses {:agentloop {:provider "anthropic" :model "m" :effort "low" :api-key-command ["k"]}}
                 :messages {:channels {} :routes []} :client ["relay-tui"]}
                "/tmp/webtool.json"))

(defn- ek
  "A stand-in eventkit tool: what it prints for each command."
  [& [{:keys [access calendars lists] :or {access {:calendar "granted" :reminders "granted"}
                                           calendars ["Home" "Work" "Birthdays"]
                                           lists ["Personal" "Shared‮"]}}]]
  (fn [_bin argv _timeout]
    (case (first argv)
      "access" access
      "calendars" {:calendars (mapv #(hash-map :title %) calendars)}
      "lists" {:lists (mapv #(hash-map :title %) lists)})))

(defn- with-dir [text f]
  (let [dir (str (fs/create-temp-dir {:prefix "relay-settings-test-"}))]
    (try (spit (str dir "/relay.edn") text)
         (f dir)
         (finally (fs/delete-tree dir)))))

(defn- env* [dir & [opts]]
  (run/stand-in-env (merge {:data-dir dir :roles (constantly roles) :ek (ek)} opts)))

(defn- opened [env]
  (let [{:keys [state effect]} (settings/start)]
    (loop [st state e effect]
      (if e
        (let [r (settings/settle st e (run/perform env e))] (recur (:state r) (:effect r)))
        st))))

(defn- walk
  "Answers each [step value] in turn; returns {:state :screens :problems}."
  [env state answers]
  (reduce (fn [acc [step value]]
            (let [r (run/answer env (:state acc) step value)]
              (-> acc (assoc :state (:state r))
                  (update :screens conj (settings/screen (:state r) (:problem r)))
                  (update :problems conj (:problem r)))))
          {:state state :screens [] :problems []}
          answers))

(defn- options [screen] (mapv #(get % "value") (get-in screen ["ask" "options"])))
(defn- all-lines [screen] (str/join "\n" (get screen "lines")))

(deftest the-list-says-what-is-on-and-closes
  (with-dir rendered
    (fn [dir]
      (let [st (opened (env* dir))
            s (settings/screen st nil)]
        (is (= "list" (get s "step")))
        (is (= ["apple" "close"] (options s)))
        (is (= "Calendar and Reminders: off" (get-in s ["ask" "options" 0 "label"])))
        (let [{:keys [screens state]} (walk (env* dir) st [["list" "close"]])]
          (is (= {"step" "closed" "title" "Settings" "lines" ["Closed."] "ask" {"kind" "none"} "done" true}
                 (last screens)))
          (is (settings/done? state)))))))

(deftest turning-it-on-end-to-end
  (with-dir rendered
    (fn [dir]
      (let [reloads (atom 0)
            env (env* dir {:reload! #(do (swap! reloads inc) {:ok true})})
            st (opened env)
            {:keys [screens state problems]}
            (walk env st [["list" "apple"] ["apple" "on"]
                          ["apple-calendars" ["0" "1"]] ["apple-lists" ["0"]]])
            [apple cals lists review] screens]
        (is (every? nil? problems))
        (is (= ["on" "back"] (options apple)))
        (is (re-find #"can't delete" (all-lines apple)))
        (is (re-find #"Steward, your main role, gets access" (all-lines apple)) "it names the main role, and asks nothing about roles")
        (is (not-any? #(= "apple-role" (get % "step")) screens))
        (is (= "multi" (get-in cals ["ask" "kind"])))
        (is (= ["0" "1" "2"] (get-in cals ["ask" "defaults"])) "turning on ticks every calendar")
        (is (= [] (get-in lists ["ask" "defaults"])))
        (testing "the list titles are safe to show, and answered by position"
          (is (= ["Personal" "Shared\\u{202e}"] (map #(get % "label") (get-in lists ["ask" "options"]))))
          (is (= ["0" "1"] (options lists))))
        (testing "the review shows the exact change"
          (is (= "review" (get review "step")))
          (is (= ["apply" "back"] (options review)))
          (is (some #{"+   \"mac-calendar\" {:kind :apple-calendar :calendars [\"Home\" \"Work\"] :to \"steward\"}"} (get review "lines"))
              (pr-str (get review "lines")))
          (is (= (slurp (str dir "/relay.edn")) rendered) "nothing is written before Apply"))
        (let [{:keys [screens problems]} (walk env state [["review" "apply"]])
              done (last screens)]
          (is (nil? (last problems)))
          (is (= "apple-done" (get done "step")))
          (is (= 1 @reloads))
          (is (re-find #"next conversation" (all-lines done)))
          (let [c (config/config-from-text dir (slurp (str dir "/relay.edn")))]
            (is (= {:kind :apple-calendar :calendars ["Home" "Work"] :to "steward"} (get-in c [:ingest "mac-calendar"])))
            (is (= {:kind :apple-reminders :lists ["Personal"] :to "steward"} (get-in c [:ingest "mac-reminders"]))))
          nil)))))

(deftest ticking-every-calendar-writes-no-calendars-key
  (with-dir rendered
    (fn [dir]
      (let [env (env* dir)
            {:keys [screens state]} (walk env (opened env) [["list" "apple"] ["apple" "on"]
                                                            ["apple-calendars" ["0" "1" "2"]] ["apple-lists" []]])
            review (last screens)]
        (is (some #(re-find #"mac-calendar\" \{:kind :apple-calendar :to \"steward\"\}" %) (get review "lines")))
        (is (not-any? #(str/includes? % "mac-reminders") (get review "lines")))
        (walk env state [["review" "apply"]])
        (is (nil? (get-in (config/config-from-text dir (slurp (str dir "/relay.edn"))) [:ingest "mac-calendar" :calendars])))))))

(defn- e-on [dir]
  (let [env (env* dir)
        {:keys [state]} (walk env (opened env) [["list" "apple"] ["apple" "on"]
                                                ["apple-calendars" ["0"]] ["apple-lists" ["0"]] ["review" "apply"]])]
    state))

(deftest clearing-every-option-is-turning-off
  ;; relay#490: it was refused with "go back and choose Turn off", out of
  ;; view below the list, on a screen with no Back.
  (with-dir rendered
    (fn [dir]
      (let [env (env* dir)
            {:keys [state problems screens]} (walk env (opened env) [["list" "apple"] ["apple" "on"]
                                                                     ["apple-calendars" []] ["apple-lists" []]])]
        (is (= :review (:at state)) "already off: a review with nothing to apply")
        (is (nil? (last problems)))
        (is (= ["back"] (options (last screens)))))
      (e-on dir)
      (let [env (env* dir)
            {:keys [state screens]} (walk env (opened env) [["list" "apple"] ["apple" "on"]
                                                            ["apple-calendars" []] ["apple-lists" []]])
            review (last screens)]
        (is (some #(str/starts-with? % "-   \"mac-calendar\"") (get review "lines")))
        (is (= ["apply" "back"] (options review)))
        (let [{:keys [screens]} (walk env state [["review" "apply"]])]
          (is (re-find #"Calendar and Reminders are off" (all-lines (last screens))))
          (is (empty? (:ingest (config/config-from-text dir (slurp (str dir "/relay.edn")))))))))))

(deftest back-on-the-review-returns-to-the-selections-as-made
  ;; relay#490: Back went to the first screen and dropped the selections.
  (with-dir rendered
    (fn [dir]
      (let [env (env* dir)
            {:keys [state screens]} (walk env (opened env) [["list" "apple"] ["apple" "on"]
                                                            ["apple-calendars" ["1"]] ["apple-lists" ["0"]]
                                                            ["review" "back"]])
            cals (last screens)]
        (is (= "apple-calendars" (get cals "step")))
        (is (= ["1"] (get-in cals ["ask" "defaults"])))
        (let [{:keys [screens]} (walk env state [["apple-calendars" ["1"]]])]
          (is (= ["0"] (get-in (last screens) ["ask" "defaults"]))))))))

(deftest saved-says-what-is-on-and-how-to-use-it-now
  (with-dir rendered
    (fn [dir]
      (let [env (env* dir)
            {:keys [screens]} (walk env (opened env) [["list" "apple"] ["apple" "on"]
                                                      ["apple-calendars" ["0"]] ["apple-lists" ["0"]] ["review" "apply"]])
            done (all-lines (last screens))]
        (is (re-find #"Steward can use 1 calendar and 1 reminder list\." done) done)
        (is (re-find #"within a minute" done) done)
        (is (re-find #"end the current conversation and start a new one" done) done)))))

(deftest turning-off
  (with-dir rendered
    (fn [dir]
      (e-on dir)
      (let [env (env* dir)
            st (opened env)
            s (settings/screen st nil)]
        (is (= "Calendar and Reminders: on for Steward" (get-in s ["ask" "options" 0 "label"])))
        (let [{:keys [screens state]} (walk env st [["list" "apple"] ["apple" "off"]])
              [apple review] screens]
          (is (= ["on" "off" "back"] (options apple)))
          (is (re-find #"Current setting: on for Steward" (all-lines apple)))
          (is (some #(str/starts-with? % "-   \"mac-calendar\"") (get review "lines")))
          (is (not-any? #(str/starts-with? % "+ ") (get review "lines")))
          (walk env state [["review" "apply"]])
          (let [c (config/config-from-text dir (slurp (str dir "/relay.edn")))]
            (is (empty? (:ingest c)))))))))

(deftest changing-keeps-the-name-and-the-other-keys-and-defaults-to-what-is-set
  (let [text (str/replace rendered #"(\n  \}\n)" "\n  \"mine\" {:kind :apple-calendar :calendars [\"Work\"] :to \"steward\" :every-minutes 30}\n  }\n")]
    (with-dir text
      (fn [dir]
        (let [env (env* dir {:main-role (constantly "notes")})
              {:keys [screens state]} (walk env (opened env) [["list" "apple"] ["apple" "on"]])
              cals (last screens)]
          (is (= ["1"] (get-in cals ["ask" "defaults"])))
          (let [{:keys [screens]} (walk env state [["apple-calendars" ["1" "2"]] ["apple-lists" []]])]
            (testing "an existing source for another role is moved to the main role, and the review shows it"
              (is (some #(re-find #"^\+ .*:to \"notes\"" %) (get (last screens) "lines")))
              (is (some #(re-find #"^- .*:to \"steward\"" %) (get (last screens) "lines")))))
          (walk env state [["apple-calendars" ["1" "2"]] ["apple-lists" []] ["review" "apply"]])
          (let [c (config/config-from-text dir (slurp (str dir "/relay.edn")))]
            (is (= {"mine" {:kind :apple-calendar :calendars ["Work" "Birthdays"] :to "notes" :every-minutes 30}}
                   (:ingest c)))))))))

(deftest macos-access-not-granted-says-where-to-allow-it-and-can-try-again
  (with-dir rendered
    (fn [dir]
      (let [granted (atom false)
            env (env* dir {:ek (fn [& a] (if @granted ((ek) (first a) (second a) (nth a 2))
                                             ((ek {:access {:calendar "denied" :reminders "not-determined"}}) (first a) (second a) (nth a 2))))})
            {:keys [screens state]} (walk env (opened env) [["list" "apple"] ["apple" "on"]])
            s (last screens)]
        (is (= "apple-access" (get s "step")))
        (is (= ["retry" "back"] (options s)))
        (is (re-find #"Privacy & Security" (all-lines s)))
        (is (re-find #"eventkit" (all-lines s)))
        (is (re-find #"Calendars: macOS reports denied" (all-lines s)))
        (reset! granted true)
        (is (= "apple-calendars" (get (last (:screens (walk env state [["apple-access" "retry"]]))) "step")))
        (testing "back leaves nothing half-made"
          (let [r (walk env state [["apple-access" "back"]])]
            (is (= "apple" (get (last (:screens r)) "step")))))))))

(deftest a-change-to-relay-edn-since-the-review-is-never-overwritten
  (with-dir rendered
    (fn [dir]
      (let [env (env* dir)
            {:keys [state]} (walk env (opened env) [["list" "apple"] ["apple" "on"]
                                                    ["apple-calendars" ["0"]] ["apple-lists" ["0"]]])
            edited (str rendered "\n;; edited by hand meanwhile\n")]
        (spit (str dir "/relay.edn") edited)
        (let [{:keys [screens problems]} (walk env state [["review" "apply"]])]
          (is (= "relay.edn changed since you reviewed this. Review it again." (last problems)))
          (is (= "review" (get (last screens) "step")))
          (is (= edited (slurp (str dir "/relay.edn"))) "nothing was written")
          (testing "and the new review applies on top of the hand edit"
            (walk env (:state (run/answer env state "review" "apply")) [["review" "apply"]])
            (let [t (slurp (str dir "/relay.edn"))]
              (is (str/includes? t ";; edited by hand meanwhile"))
              (is (str/includes? t "mac-calendar")))))))))

(deftest the-write-keeps-permissions-and-leaves-no-temporary-file
  (with-dir rendered
    (fn [dir]
      (fs/set-posix-file-permissions (str dir "/relay.edn") "rw-------")
      (let [env (env* dir)]
        (walk env (opened env) [["list" "apple"] ["apple" "on"]
                                ["apple-calendars" ["0"]] ["apple-lists" []] ["review" "apply"]])
        (is (= "rw-------" (fs/posix->str (fs/posix-file-permissions (str dir "/relay.edn")))))
        (is (= ["relay.edn"] (map fs/file-name (fs/list-dir dir))))))))

(deftest a-refusal-from-relays-own-reading-is-shown-and-cannot-be-applied
  (let [text (pr-str {:timezone "UTC" :default-harness :agentloop
                      :harnesses {:agentloop {:kind :agentloop :api-key-command ["true"] :bin "/nonexistent/agentloop"}}
                      :dead-letter-handler "steward"
                      :house {:mounts [{:path "/Users/someone/Finance" :trusted true}]}
                      :grants {"steward" {:may-add true} "notes" {:shell true :edit ["/Users/someone/Finance"]}}})]
    (with-dir text
      (fn [dir]
        (let [env (env* dir {:main-role (constantly "notes")})
              {:keys [screens state]} (walk env (opened env) [["list" "apple"] ["apple" "on"]
                                                              ["apple-calendars" ["0"]] ["apple-lists" []]])
              review (last screens)]
          (is (= ["back"] (options review)))
          (is (re-find #"cannot have :edit" (get review "problem" (all-lines review))) (all-lines review))
          (let [r (walk env state [["review" "apply"]])]
            (is (some? (last (:problems r))))
            (is (= text (slurp (str dir "/relay.edn"))))))))))

(deftest a-file-set-by-hand-is-said-so
  (let [text (str/replace rendered #"(\n  \}\n)"
                          (str "\n  \"a\" {:kind :apple-calendar :to \"steward\"}\n  \"b\" {:kind :apple-calendar :to \"steward\"}\n  }\n"))]
    (with-dir text
      (fn [dir]
        (let [env (env* dir)
              st (opened env)
              {:keys [screens]} (walk env st [["list" "apple"]])
              apple (last screens)]
          (is (= "Calendar and Reminders: edited manually in relay.edn"
                 (get-in (settings/screen st nil) ["ask" "options" 0 "label"])))
          (is (= ["back"] (options apple)))
          (is (re-find #"edited manually in relay.edn" (all-lines apple))))))))

(deftest a-late-answer-gets-the-current-screen-and-a-problem
  (with-dir rendered
    (fn [dir]
      (let [env (env* dir)
            st (opened env)
            r (run/answer env st "apple-calendars" ["0"])]
        (is (= "That question is no longer on screen." (:problem r)))
        (is (= "list" (get (settings/screen (:state r) (:problem r)) "step")))
        (is (= "That question is no longer on screen." (get (settings/screen (:state r) (:problem r)) "problem")))))))

(deftest a-broken-file-says-so-and-closes
  (with-dir rendered
    (fn [dir]
      (fs/delete (str dir "/relay.edn"))
      (let [env (env* dir)
            st (opened env)
            s (settings/screen st nil)]
        (is (= "error" (get s "step")))
        (is (= "continue" (get-in s ["ask" "kind"])))
        (is (settings/done? (:state (run/answer env st "error" "ok"))))))))

(deftest every-string-on-a-screen-is-safe-to-show
  (with-dir rendered
    (fn [dir]
      (let [env (env* dir {:main-role (constantly "notes") :ek (ek {:calendars ["Home‮ https://evil.example/x" "a\nb"] :lists ["L\u200b"]})})
            {:keys [screens]} (walk env (opened env) [["list" "apple"] ["apple" "on"]
                                                      ["apple-calendars" ["0" "1"]] ["apple-lists" ["0"]]])
            strings (fn strings [x] (cond (string? x) [x] (map? x) (mapcat strings (vals x)) (sequential? x) (mapcat strings x) :else []))]
        (doseq [s (mapcat strings screens)]
          (is (not (re-find #"[\u0000-\u0008\u000b-\u001f\u007f‮]" s)) (pr-str s))
          (is (not (str/includes? s "https://evil.example")) (pr-str s)))
        ;; and the file holds no hidden character either
        (let [{:keys [state]} (walk env (opened env) [["list" "apple"] ["apple" "on"]
                                                      ["apple-calendars" ["0"]] ["apple-lists" ["0"]]])]
          (is (nil? (last (:problems (walk env state [["review" "apply"]])))) (pr-str (:review state)))
          (is (not (re-find #"[\u0000-\u0008\u000b-\u001f‮]" (slurp (str dir "/relay.edn")))))
          (is (= ["Home‮ https://evil.example/x"]
                 (:calendars (get-in (edn/read-string (slurp (str dir "/relay.edn"))) [:ingest "mac-calendar"])))))))))

(defn- big-vector-text
  "relay.edn with one reminders source whose list titles are one to a line."
  [n]
  (str/replace rendered #"(\n  \}\n)"
               (str "\n  \"mine\" {:kind :apple-reminders :to \"steward\" :lists [\n"
                    (str/join "\n" (map #(str "    \"List " % "\"") (range n))) "]}\n  }\n")))

(defn- changed-lines [old new]
  (let [freq (fn [t] (frequencies (str/split-lines t)))
        o (freq old) n (freq new)]
    {:removed (reduce + (for [[l c] o] (max 0 (- c (get n l 0)))))
     :added (reduce + (for [[l c] n] (max 0 (- c (get o l 0)))))}))

(defn- edit-off [text] ((requiring-resolve 'relay.settings-edit/edit) text {}))

(deftest apply-is-offered-only-when-every-changed-line-is-on-the-screen
  (doseq [n [3 45 120 450]]
    (let [text (big-vector-text n)]
      (with-dir text
        (fn [dir]
          (let [env (env* dir)
                {:keys [screens]} (walk env (opened env) [["list" "apple"] ["apple" "off"]])
                review (last screens)
                lines (get review "lines")
                shown (count (filter #(re-find #"^[-+] " %) lines))
                {:keys [removed added]} (changed-lines text (edit-off text))]
            (if (<= (+ removed added) settings/max-diff-lines)
              (do (is (= (+ removed added) shown) (str n " lines"))
                  (is (= ["apply" "back"] (options review))))
              (do (is (zero? shown))
                  (is (= ["back"] (options review)))
                  (is (re-find #"too large to review here" (all-lines review))))))))))
  (testing "a refused Apply writes nothing"
    (let [text (big-vector-text 450)]
      (with-dir text
        (fn [dir]
          (let [env (env* dir)
                {:keys [state]} (walk env (opened env) [["list" "apple"] ["apple" "off"]])
                r (run/answer env state "review" "apply")]
            (is (some? (:problem r)))
            (is (= text (slurp (str dir "/relay.edn"))))))))))

(deftest the-review-checks-with-relays-whole-loading-so-a-home-path-is-not-refused
  ;; Codex round 2: the review once ran resolve-config on the raw text,
  ;; without the ~ expansion load-config does, so a mount written as
  ;; ~/Documents (which relay loads) refused every change.
  (let [text (pr-str (-> (edn/read-string rendered)
                         (assoc :house {:mounts ["~/Documents"]})
                         (assoc-in [:grants "steward" :shell] true)))]
    (with-dir text
      (fn [dir]
        (is (map? (config/config-from-text dir text)) "relay itself loads this file")
        (let [env (env* dir)
              {:keys [screens state]} (walk env (opened env) [["list" "apple"] ["apple" "on"]
                                                              ["apple-calendars" ["0"]] ["apple-lists" []]])
              review (last screens)]
          (is (= ["apply" "back"] (options review)) (pr-str (get review "problem")))
          (is (= "apple-done" (get (last (:screens (walk env state [["review" "apply"]]))) "step"))))))))

(deftest a-main-role-that-cannot-have-it-is-said-so-on-the-apple-screen
  (doseq [main ["scout" "gone"]]
    (with-dir rendered
      (fn [dir]
        (let [env (env* dir {:main-role (constantly main)})
              {:keys [screens problems state]} (walk env (opened env) [["list" "apple"] ["apple" "on"]])]
          (is (some? (last problems)) main)
          (is (= "apple" (get (last screens) "step")))
          (is (= :apple (:at state)))
          (is (= rendered (slurp (str dir "/relay.edn")))))))))

(deftest a-changed-title-shows-the-source-it-is-in
  ;; relay#490: a Change showed bare titles, with nothing saying which
  ;; source or key they belong to.
  (with-dir rendered
    (fn [dir]
      (let [lists (mapv #(str "A reminder list with a long name, number " %) (range 12))
            env (env* dir {:ek (ek {:lists lists})})
            all (mapv str (range 12))
            {:keys [state]} (walk env (opened env) [["list" "apple"] ["apple" "on"] ["apple-calendars" ["0"]]
                                                    ["apple-lists" all] ["review" "apply"]])
            {:keys [screens]} (walk env (opened env) [["list" "apple"] ["apple" "on"] ["apple-calendars" ["0"]]
                                                      ["apple-lists" (vec (remove #{"5"} all))]])
            lines (get (last screens) "lines")
            del (first (keep-indexed #(when (str/starts-with? %2 "- ") %1) lines))
            context (last (filter #(and (str/starts-with? % "  ") (not= "  ..." %)) (take del lines)))]
        (is (= :apple-done (:at state)))
        (is (some? del) (str/join "\n" lines))
        (is (re-find #"mac-reminders|:lists" (str context)) (str/join "\n" lines))))))
