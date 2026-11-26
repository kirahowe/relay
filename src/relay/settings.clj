(ns relay.settings
  "/setup: the screens a person turns relay's features on and off with,
  and what each answer leads to. Pure. relay.settings-run is the shell
  that carries out its effects (macOS access, EventKit, writing relay.edn).

  It is built like first run (relay.firstrun): a state, `screen` to draw
  it, `submit` for an answer and `settle` for the result of an effect,
  both returning {:state s} with :problem when what was given is refused,
  and :effect, a thing the shell must do. Every client draws the same
  screens and decides nothing.

  Only the operator reaches this. It is a pair of methods on a client's
  connection (_relay/settings and _relay/settings/answer in relay.hub), as
  _relay/reply is, and nothing a role can call leads here: no tool, card
  op, page op or press, and no surface function. A role may suggest
  /setup in words. It cannot change a setting.

  The one item so far is Calendar and reminders on this Mac: a role gets
  Kira's calendar (read, as outside text) and the reminder lists she picks
  (read, add, edit, complete and reopen, never delete). It is an :ingest
  source of each Apple kind in relay.edn (relay.settings-edit makes the
  edit). Nothing is written until she has seen the exact change and
  pressed Apply, and the write only lands on the file she reviewed.

  A state is {:at step :loaded {:text :hash :roles :facts} :draft :choices
  :review}. Every string in a screen is already safe to show: titles come
  from EventKit, where a shared calendar's owner wrote them, and from
  roles, so each goes through relay.text/safe-line, and the answers to
  the screens that list them are positions, never the titles."
  (:require [clojure.string :as str]
            [relay.settings-edit :as edit]
            [relay.text :as text])
  (:import (java.security MessageDigest)))

;; --- small things

(defn text-hash
  "A fingerprint of relay.edn's text, to tell whether it changed between
  the review and the write."
  [s]
  (let [d (.digest (MessageDigest/getInstance "SHA-256") (.getBytes (str s) "UTF-8"))]
    (apply str (map #(format "%02x" (bit-and % 0xff)) d))))

(defn- outside
  "Text from a title relay did not write, ready to show."
  [s]
  (text/safe-line ["contaminated"] (str s)))

(defn- role-title
  "A role's title as it is shown: ready to show, as the roster's is."
  [{:keys [id title labels]}]
  (text/safe-line labels (if (str/blank? title) id title)))

(defn- joined [xs]
  (case (count xs)
    0 ""
    1 (first xs)
    (str (str/join ", " (butlast xs)) " and " (last xs))))

(defn- role-label
  "How a configured :to is named: the role's title when it is one, else
  the id as written."
  [roles id]
  (if-let [r (first (filter #(= id (:id %)) roles))] (role-title r) (outside id)))

;; --- what relay.edn says now

(defn facts
  "What /setup reads of relay.edn's text: {:apple {:calendar :reminders}}
  (relay.settings-edit/inspect's :ok) or {:unsafe why}."
  [text]
  (edit/inspect text))

(defn- apple-on? [{:keys [apple]}] (boolean (and apple (or (:calendar apple) (:reminders apple)))))

(defn- apple-roles
  "The ids of the roles the current Apple sources go to, in order, once each."
  [{:keys [apple]}]
  (vec (distinct (keep :to [(:calendar apple) (:reminders apple)]))))

(defn- apple-summary
  "One line on what is on now."
  [roles f]
  (let [{:keys [calendar reminders]} (:apple f)]
    (if-not (apple-on? f)
      "Now: off."
      (str "Now: on for " (joined (map #(role-label roles %) (apple-roles f))) ". "
           (cond (nil? calendar) "Calendar: not read. "
                 (:calendars calendar) (str "Calendars: " (joined (map outside (:calendars calendar))) ". ")
                 :else "Calendars: all of them. ")
           (if reminders
             (str "Reminder lists: " (joined (map outside (:lists reminders))) ".")
             "Reminders: not read.")))))

(defn- load-facts [{:keys [text] :as loaded}]
  (let [r (facts text)]
    (assoc loaded :facts (if (:unsafe r) {:unsafe (:unsafe r)} (assoc r :apple (:ok r))))))

(defn- eligible-roles
  "The roles Calendar and reminders may go to: any role that is not
  public."
  [roles]
  (vec (remove :public? roles)))

;; --- the states

(defn start
  "A new settings flow: it first has relay read relay.edn and the roles."
  []
  {:state {:at :loading} :effect {:effect :load}})

(defn- at [state step] (assoc state :at step))

(defn current
  "The step a state is on, a keyword, or nil when there is none (loading,
  or closed)."
  [{:keys [at]}]
  (when-not (#{:loading :closed} at) at))

(defn done? [state] (= :closed (:at state)))

(defn- bin-of
  "The :bin of the first Apple source that names one, or nil."
  [state]
  (let [{:keys [calendar reminders]} (get-in state [:loaded :facts :apple])]
    (some :bin [calendar reminders])))

;; --- screens

(defn- opt [value label] {"value" value "label" label})

(defn- plain [step title lines ask]
  {"step" step "title" title "lines" (vec lines) "ask" ask "done" false})

(defn- choice [options default] {"kind" "choice" "options" (vec options) "default" default})

(defn- item-label [{:keys [roles] :as loaded}]
  (let [f (:facts loaded)]
    (str "Calendar and reminders on this Mac: "
         (cond (:unsafe f) "set by hand in relay.edn"
               (apple-on? f) (str "on for " (joined (map #(role-label roles %) (apple-roles f))))
               :else "off"))))

(defn items
  "What can be turned on, as data, each {:id :title :state}, from the
  loaded relay.edn."
  [loaded]
  [{:id "apple" :title "Calendar and reminders on this Mac" :label (item-label loaded)}])

(def ^:private permission-lines
  ["relay can give one role your Mac's calendar and reminders."
   "It reads your calendar. Invites carry other people's words, so relay treats what it reads there as outside text."
   "It reads the reminders in the lists you choose, and can add, edit, complete and reopen reminders there. It can never delete one."])

(defn- access-problem-lines
  "What is missing, as the eventkit tool said it."
  [{:keys [error calendar reminders]}]
  (if error
    [(outside error)]
    (let [bad (fn [what v] (when-not (= "granted" (str v)) (str what ": macOS says " (outside v) ".")))]
      (vec (remove nil? [(bad "Calendars" calendar) (bad "Reminders" reminders)])))))

(def ^:private access-lines
  ["Open System Settings, then Privacy & Security, then Calendars, and allow the program named eventkit. Do the same under Reminders."
   "macOS asks the program that started relay. When relay runs in the background, that question may not appear, so allowing it there by hand is the sure way."
   "Then choose Try again."])

(def max-diff-lines
  "The most changed lines a review shows. A change past it is not offered
  for Apply, since it could not be read whole."
  400)

(defn- diff-lines
  "The lines that differ between two texts as \"- \" and \"+ \" lines,
  from a longest common subsequence, with \"  ...\" where unchanged lines
  were left out. Every changed line is in it."
  [old new]
  (let [a (vec (str/split-lines old))
        b (vec (str/split-lines new))
        n (count a) m (count b)
        tbl (let [t (make-array Integer/TYPE (inc n) (inc m))]
              (doseq [i (range (dec n) -1 -1) j (range (dec m) -1 -1)]
                (aset t i j (int (if (= (a i) (b j))
                                   (inc (aget t (inc i) (inc j)))
                                   (max (aget t (inc i) j) (aget t i (inc j)))))))
              t)
        ops (loop [i 0 j 0 acc []]
              (cond
                (and (< i n) (< j m) (= (a i) (b j))) (recur (inc i) (inc j) (conj acc [:same (a i)]))
                (and (< i n) (or (>= j m) (>= (aget tbl (inc i) j) (aget tbl i (inc j))))) (recur (inc i) j (conj acc [:del (a i)]))
                (< j m) (recur i (inc j) (conj acc [:add (b j)]))
                :else acc))
        shown (loop [ops ops gap? false acc []]
                (if-let [[k l] (first ops)]
                  (case k
                    :same (recur (rest ops) (boolean (seq acc)) acc)
                    :del (recur (rest ops) false (cond-> acc gap? (conj "  ...") true (conj (str "- " l))))
                    :add (recur (rest ops) false (cond-> acc gap? (conj "  ...") true (conj (str "+ " l)))))
                  acc))]
    shown))

(defn- yes-no-line [{:keys [draft]}]
  (if (:enable? draft)
    "Apply writes this to relay.edn, and relay uses it without restarting."
    "Apply takes the Calendar and reminders source out of relay.edn. Nothing in Calendar or Reminders is touched."))

(defn screen
  "What a client draws for a state, as JSON-ready data with string keys,
  like relay.firstrun/screen. \"ask\" kinds: \"choice\" (\"options\", the
  \"default\"), \"multi\" (\"options\" and \"defaults\", the values ticked
  at first; its answer is an array of the ticked values), \"continue\"
  (Enter sends \"ok\") and \"none\" (the screen ends). \"problem\" is why
  the last answer was refused."
  [{:keys [loaded draft choices review] :as state} problem]
  (let [with-problem (fn [m] (cond-> m problem (assoc "problem" (text/visible-line problem))))
        roles (:roles loaded)]
    (with-problem
      (case (:at state)
        :loading (plain "loading" "Settings" ["relay is reading its settings."] {"kind" "none"})
        :closed {"step" "closed" "title" "Settings" "lines" ["Closed."] "ask" {"kind" "none"} "done" true}
        :error (plain "error" "Settings cannot open" [(outside (:why state))] {"kind" "continue"})
        :list
        (plain "list" "Settings"
               ["These are the things relay may use. Only you change them, here. No role can."]
               (choice (concat (for [{:keys [id label]} (items loaded)] (opt id label))
                               [(opt "close" "Close")])
                       "apple"))
        :apple
        (let [f (:facts loaded)]
          (if (:unsafe f)
            (plain "apple" "Calendar and reminders on this Mac"
                   (concat permission-lines
                           [(str "This was set by hand in relay.edn (" (text/visible-line (:unsafe f)) "), so it cannot be changed here. Edit relay.edn yourself.")])
                   (choice [(opt "back" "Back")] "back"))
            (plain "apple" "Calendar and reminders on this Mac"
                   (concat permission-lines [(apple-summary roles f)])
                   (choice (concat (if (apple-on? f)
                                     [(opt "on" "Change") (opt "off" "Turn off")]
                                     [(opt "on" "Turn on")])
                                   [(opt "back" "Back")])
                           "on"))))
        :apple-role
        (plain "apple-role" "Which role gets it?"
               ["Pick the role that reads your calendar and manages reminders in the lists you choose next. A role that reads the web cannot have it."]
               (choice (for [r (eligible-roles roles)] (opt (:id r) (role-title r)))
                       (:default-role draft)))
        :apple-access
        (plain "apple-access" "macOS has not allowed it yet"
               (concat (:access-lines state) access-lines)
               (choice [(opt "retry" "Try again") (opt "back" "Back")] "retry"))
        :apple-calendars
        (plain "apple-calendars" "Which calendars may it read?"
               (cond-> ["Tick the calendars the role may read. If you tick every one, relay reads all of them, including calendars you add later."
                        "Tick none to leave your calendar out."]
                 (empty? (:calendars choices)) (conj "relay found no calendars on this Mac."))
               {"kind" "multi"
                "options" (vec (map-indexed (fn [i t] (opt (str i) (outside t))) (:calendars choices)))
                "defaults" (vec (:calendar-defaults draft))})
        :apple-lists
        (plain "apple-lists" "Which reminder lists may it use?"
               (cond-> ["Tick only lists that are yours alone. relay cannot tell whether an iCloud list is shared, and the role can add and change reminders in every list you tick, which anyone you share it with would see."
                        "Tick none to leave reminders out."]
                 (empty? (:lists choices)) (conj "relay found no reminder lists on this Mac."))
               {"kind" "multi"
                "options" (vec (map-indexed (fn [i t] (opt (str i) (outside t))) (:lists choices)))
                "defaults" (vec (:list-defaults draft))})
        :review
        (let [{:keys [diff refusal same? too-large]} review
              blocked? (boolean (or refusal same? too-large))]
          (plain "review" "Review the change"
                 (concat ["relay.edn will change:"]
                         (cond too-large [(str "  (more than " max-diff-lines " lines)")]
                               same? ["  (nothing: it already says this)"]
                               :else (map outside diff))
                         (cond too-large ["This change is too large to review here. Edit relay.edn by hand."]
                               refusal [(str "relay would refuse this: " (outside refusal))]
                               same? []
                               :else [(yes-no-line state)]))
                 (choice (concat (when-not blocked? [(opt "apply" "Apply")]) [(opt "back" "Back")])
                         (if blocked? "back" "apply"))))
        :apple-done
        (plain "apple-done" "Saved"
               (:done-lines state)
               {"kind" "continue"})))))

;; --- the draft

(defn- positions
  "The titles at the positions `values` name, or nil when one is not an
  offered position."
  [titles values]
  (when (and (sequential? values) (every? string? values))
    (let [idx (map #(when (re-matches #"\d{1,6}" %) (parse-long %)) values)]
      (when (and (every? some? idx) (every? #(< % (count titles)) idx) (= (count idx) (count (set idx))))
        (mapv titles (sort idx))))))

(defn- indexes-of [titles wanted]
  (vec (keep-indexed (fn [i t] (when (some #{t} wanted) (str i))) titles)))

(defn- distinct-titles [xs] (vec (distinct (filter string? xs))))

(defn- want-of
  "What the Apple sources should be, from the draft. Every calendar
  ticked is no :calendars at all, which relay reads as all of them."
  [{:keys [role calendars lists all-calendars]}]
  (cond-> {}
    (seq calendars) (assoc :calendar (cond-> {:to role}
                                       (not= (set calendars) (set all-calendars)) (assoc :calendars (vec calendars))))
    (seq lists) (assoc :reminders {:lists (vec lists) :to role})))

(defn- build-review
  "The review of the draft against the loaded text: {:text :diff
  :too-large :same? :want}. Whether relay would accept the new text is
  not decided here: relay's whole loading (config/config-from-text)
  expands paths and reads connection files, so the shell checks it, as
  the :check effect, and settle records its :refusal."
  [state]
  (let [{:keys [text]} (:loaded state)
        want (if (get-in state [:draft :enable?]) (want-of (:draft state)) {})
        new (edit/edit text want)
        diff (diff-lines text new)
        big? (> (count (remove #{"  ..."} diff)) max-diff-lines)]
    {:text new :diff (if big? [] diff) :too-large big? :same? (= text new) :want want}))

(defn- go-review
  "On to the review. `problem`, when given, is said on the review screen
  once the check is back (an effect's answer carries no problem of its
  own through the hub)."
  ([state] (go-review state nil))
  ([state problem]
   (let [state (at state :review)]
     (try
       (let [review (build-review state)
             state (assoc state :review (cond-> review problem (assoc :say problem)))]
         (if (or (:same? review) (:too-large review))
           (cond-> {:state state} problem (assoc :problem problem))
           {:state state :effect {:effect :check :text (:text review)}}))
       (catch Exception e
         (cond-> {:state (assoc state :review {:text (get-in state [:loaded :text]) :diff [] :same? false
                                               :refusal (or (ex-message e) "relay cannot make that change")})}
           problem (assoc :problem problem)))))))

(defn- done-lines [roles draft]
  (if (:enable? draft)
    (let [who (role-label roles (:role draft))]
      [(str "Calendar and reminders are on for " who ".")
       (str who " gets the calendar and reminder tools in its next conversation. A conversation already open keeps what it started with.")
       "relay reads your calendar and reminders again every few minutes."])
    ["Calendar and reminders are off."
     "relay no longer reads them. The role loses its calendar and reminder tools in its next conversation. Nothing in Calendar or Reminders was changed."]))

;; --- answering

(defn submit
  "Applies `value`, the answer to the question named `step`: a text, or
  for a \"multi\" ask a vector of texts. An answer to a question that is
  not being asked (it arrived late) is refused with the current screen.
  Returns {:state s :problem p :effect e}."
  [state step value]
  (let [now (current state)
        loaded (:loaded state)
        refuse (fn [p] {:state state :problem p})]
    (cond
      (not= (some-> now name) (str step)) (refuse "That question is no longer being asked.")
      :else
      (case now
        :list (case value
                "apple" {:state (at state :apple)}
                "close" {:state (at state :closed)}
                (refuse "Choose one of the options."))
        :apple (case value
                 "back" {:state (at state :list)}
                 "off" (if (and (apple-on? (:facts loaded)) (not (:unsafe (:facts loaded))))
                         (go-review (assoc state :draft {:enable? false}))
                         (refuse "Calendar and reminders are not on."))
                 "on" (if (:unsafe (:facts loaded))
                        (refuse "Choose one of the options.")
                        (let [ok (eligible-roles (:roles loaded))
                              cur (first (filter (set (map :id ok)) (apple-roles (:facts loaded))))
                              main (:main-role loaded)
                              dflt (or cur (first (filter #{main} (map :id ok))) (:id (first ok)))]
                          (if dflt
                            {:state (-> state (at :apple-role) (assoc :draft {:enable? true :default-role dflt}))}
                            (refuse "No role can have it: every role reads the web."))))
                 (refuse "Choose one of the options."))
        :apple-role (if (some #(= value (:id %)) (eligible-roles (:roles loaded)))
                      {:state (assoc-in state [:draft :role] value)
                       :effect {:effect :access :bin (bin-of state)}}
                      (refuse "Choose one of the roles."))
        :apple-access (case value
                        "retry" {:state state :effect {:effect :access :bin (bin-of state)}}
                        "back" {:state (-> state (at :apple) (dissoc :draft))}
                        (refuse "Choose one of the options."))
        :apple-calendars (if-let [titles (positions (:calendars (:choices state)) value)]
                           {:state (-> state (at :apple-lists) (assoc-in [:draft :calendars] titles))}
                           (refuse "Tick only calendars from the list."))
        :apple-lists (if-let [titles (positions (:lists (:choices state)) value)]
                       (if (and (empty? titles) (empty? (get-in state [:draft :calendars])))
                         (refuse "Tick at least one calendar or list, or go back and choose Turn off.")
                         (go-review (assoc-in state [:draft :lists] titles)))
                       (refuse "Tick only lists from the list."))
        :review (case value
                  "back" {:state (at state :apple)}
                  "apply" (let [{:keys [refusal same? too-large text]} (:review state)]
                            (if (or refusal same? too-large)
                              (refuse "There is nothing to apply.")
                              {:state state :effect {:effect :apply :text text :expect-hash (:hash loaded)}}))
                  (refuse "Choose one of the options."))
        :apple-done {:state (at state :list)}
        :error {:state (at state :closed)}))))

(defn- granted? [{:keys [error calendar reminders]}]
  (and (not error) (= "granted" (str calendar)) (= "granted" (str reminders))))

(defn settle
  "Carries on from an effect's result, which the shell got by doing it.
  Results: :check {} or {:problem s} (relay would refuse the text);
  :load {:text :hash :roles :main-role} or {:problem s};
  :access {:calendar :reminders} or {:error s}; :choices {:calendars
  :lists} (titles) or {:problem s}; :apply {:ok true :hash h
  :reload-problem s}, {:stale true :load {...}} or {:problem s}."
  [state {:keys [effect]} result]
  (case effect
    :check (let [say (get-in state [:review :say])]
             (cond-> {:state (update state :review #(-> % (assoc :refusal (:problem result)) (dissoc :say)))}
               say (assoc :problem say)))
    :load (if (:problem result)
            {:state (assoc (at state :error) :why (:problem result))}
            {:state (-> state (at :list) (assoc :loaded (load-facts (select-keys result [:text :hash :roles :main-role]))))})
    :access (cond
              (granted? result) {:state state :effect {:effect :choices :bin (bin-of state)}}
              :else {:state (-> state (at :apple-access)
                                (assoc :access-lines (access-problem-lines result)))})
    :choices (if (:problem result)
               {:state (-> state (at :apple-access) (assoc :access-lines [(outside (:problem result))]))}
               (let [cals (distinct-titles (:calendars result))
                     lists (distinct-titles (:lists result))
                     {:keys [calendar reminders]} (get-in state [:loaded :facts :apple])
                     cal-defaults (if (and calendar (:calendars calendar))
                                    (indexes-of cals (:calendars calendar))
                                    (mapv str (range (count cals))))
                     list-defaults (indexes-of lists (:lists reminders))]
                 {:state (-> state (at :apple-calendars)
                             (assoc :choices {:calendars cals :lists lists})
                             (update :draft assoc :all-calendars cals :calendar-defaults cal-defaults :list-defaults list-defaults))}))
    :apply (cond
             (and (:stale result) (get-in result [:load :problem]))
             {:state state :problem (get-in result [:load :problem])}
             (:stale result)
             (let [loaded (load-facts (merge (select-keys (:loaded state) [:roles :main-role])
                                             (select-keys (:load result) [:text :hash :roles :main-role])))
                   state (assoc state :loaded loaded)]
               (if (:unsafe (:facts loaded))
                 {:state (-> state (at :apple) (dissoc :draft)) :problem "relay.edn changed since you reviewed this, and now needs a hand edit."}
                 (go-review state "relay.edn changed since you reviewed this. Review it again.")))
             (:problem result) {:state state :problem (:problem result)}
             :else
             (let [loaded (load-facts (assoc (:loaded state) :text (get-in state [:review :text]) :hash (:hash result)))
                   draft (:draft state)]
               {:state (-> state (at :apple-done) (assoc :loaded loaded)
                           (assoc :done-lines (cond-> (done-lines (:roles loaded) draft)
                                                (:reload-problem result)
                                                (conj (str "relay.edn is saved, but the running relay kept its old settings: " (outside (:reload-problem result))
                                                           ". Restart relay to use it."))))
                           (dissoc :draft :review :choices))}))))
