(ns relay.firstrun
  "First run: what relay asks a newcomer, and what it does with the
  answers. Pure. relay.firstrun-run is the shell that speaks it over
  ACP and carries out its effects (the keychain, the model check, files,
  brew services).

  Every question, its wording, its checks and the files it leads to are
  here, so every client (relay-tui now, the macOS and iOS apps later)
  draws the same first run from the same screens and answers it through
  the same two methods, `_relay/setup` and `_relay/setup/answer`. A
  client draws what a screen says and sends what was typed. It decides
  nothing.

  A first run asks two things: the Anthropic API key, and where to keep
  the data. The last step offers to keep relay running in the background.
  Everything else takes relay's default.

  State is {:ctx :steps :at :answers}. `submit` and `settle` return
  {:state s} for a state to draw, with :problem when what was given is
  refused, or also :effect, a thing the shell must do, whose result goes
  back through `settle`. The API key is never kept: it is in an effect
  only, from the answer to the check to the keychain, and never in a
  state, a screen or a message of relay's."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [relay.config :as config]
            [relay.setup :as setup])
  (:import (java.nio.file Paths)))

;; --- where a run stands

(defn expand-home
  "A leading ~ expanded to `home`."
  [home path]
  (cond (= "~" path) home
        (str/starts-with? path "~/") (str home (subs path 1))
        :else path))

(defn situation
  "What relay does when opened, from what it can see. `facts` is
  {:data the --data given, or nil; :config the per-user config file as
  {:state :absent|:readable|:unreadable :data its :data, if any};
  :home; :has-relay-edn? a function of a directory}. Nothing is read
  here.

    {:mode :ready :dir d}     there is a setup: open the dashboard
    {:mode :setup :dir d? :writes-config? bool :offers-service? bool}
                              there is none. :dir is nil when the first
                              run asks where to keep the data
    {:mode :blocked :why s}   the config file is there but says nothing
                              relay may use

  The config file is Kira's, never rewritten: it is written only when it
  is absent, and a first run that was told the directory (by --data, or
  by the file) does not write it."
  [{:keys [data config home has-relay-edn?]}]
  (let [dir-of #(expand-home home %)]
    (cond
      (some? data)
      (let [d (dir-of data)]
        (if (has-relay-edn? d)
          {:mode :ready :dir d}
          {:mode :setup :dir d :writes-config? false :offers-service? false}))
      (= :absent (:state config))
      {:mode :setup :dir nil :writes-config? true :offers-service? true}
      (and (= :readable (:state config)) (string? (:data config)) (not (str/blank? (:data config))))
      (let [d (dir-of (:data config))]
        (if (has-relay-edn? d)
          {:mode :ready :dir d}
          {:mode :setup :dir d :writes-config? false :offers-service? true}))
      :else
      {:mode :blocked
       :why (str "relay found its settings file but it does not say where the data is, and relay "
                 "never changes that file. Add {:data \"~/relay\"} to it, or run relay --data <folder>.")})))

;; --- the two answers' checks

(defn clean-key
  "What was pasted, without the whitespace around it a paste brings."
  [s]
  (some-> s str str/trim))

(defn key-problem
  "Why a pasted API key cannot be one, or nil. Only what can be told
  without asking Anthropic; the check that matters is the call."
  [k]
  (let [k (clean-key k)]
    (cond
      (str/blank? k) "Paste your API key here."
      (not (re-matches #"[A-Za-z0-9][A-Za-z0-9_\-]{19,399}" k))
      "That does not look like an API key: it has spaces or odd characters, or is too short. Paste it again."
      :else nil)))

(defn expand-path
  "A path as typed, to an absolute normal path with ~ expanded, or nil
  when it cannot be one. Pure: it asks the file system nothing."
  [home s]
  (let [s (some-> s str str/trim)]
    (when (and (seq s) (<= (count s) 300) (not (re-find #"[\p{Cntrl}]" s)))
      (let [p (expand-home home s)]
        (when (str/starts-with? p "/")
          (try (let [n (str (.normalize (Paths/get p (make-array String 0))))]
                 (when (not= "/" n) n))
               (catch Exception _ nil)))))))

(def dir-kinds
  "What a path can be, as the shell finds it:
  :creatable   nothing there, and relay can make it
  :empty       an empty folder
  :has-relay   a folder that already holds a relay.edn
  :relay-data  a folder with a relay log but no relay.edn: relay data
               whose settings went missing
  :in-use      a folder with other things in it
  :file        a file
  :unwritable  relay cannot write there"
  #{:creatable :empty :has-relay :relay-data :in-use :file :unwritable})

(defn dir-problem
  "Why relay will not keep its data at a path of this kind, or nil."
  [kind]
  (case kind
    (:creatable :empty) nil
    :has-relay "relay already keeps data there. Pick a new folder."
    :relay-data "That folder looks like relay data whose settings file is missing. relay will not set it up again over that. Pick a new folder."
    :in-use "That folder has other things in it. Pick a new one, so relay's files stay apart from yours."
    :file "That is a file, not a folder. Pick a new folder."
    :unwritable "relay cannot write there. Pick another folder."
    "relay cannot use that folder. Pick another."))

(defn suggest-dir
  "Where to suggest keeping the data: the first of a few plain names in
  the home folder that is free. `usable?` says whether a path is."
  [home usable?]
  (or (first (filter usable? (map #(str home "/" %) (concat ["relay" "relay-data"] (map #(str "relay-" %) (range 2 10))))))
      (str home "/relay-data")))

(defn tilde
  "A path with the home folder shown as ~, for people."
  [home path]
  (if (str/starts-with? (str path) (str home "/")) (str "~" (subs path (count home))) path))

;; --- the steps

(defn blocked
  "The state of a first run that stops at a notice."
  [why]
  {:blocked why})

(def key-stored-notice
  "Why first run stops when the key the keychain already holds is refused."
  (str "Your keychain holds a relay key from an earlier setup, and Anthropic does not accept it. "
       "relay never replaces it. Remove or fix the keychain item named relay-anthropic yourself, "
       "then run relay again."))

(defn- told-dir-notice
  "Why first run stops when it was told a folder (by --data or the config
  file) that it may not set up, or nil."
  [dir kind]
  (when (and kind (not (contains? #{:creatable :empty} kind)))
    (str "relay was told to keep its data in " dir ". " (dir-problem kind)
         " Run relay with another --data folder, or fix the folder.")))

(defn start
  "The state a first run begins in, for a `situation` of mode :setup.
  `ctx` has :situation, :home, :zone, :suggested (the directory to
  suggest), :brew? (brew is there to offer the service), :agentloop and
  :relay-tui (their paths, or nil), :key-stored? (the keychain already
  holds relay's key: the first step then checks that key instead of asking
  for one) and :dir-kind (what the situation's own folder is,
  as dir-kinds says). First run never replaces an existing key, and never
  goes on into a folder it was told to use that is not empty or free: it stops at
  a notice instead."
  [{:keys [situation brew? key-stored? dir-kind home] :as ctx}]
  (if-let [why (some-> (:dir situation) (told-dir-notice dir-kind))]
    (assoc (blocked why) :ctx ctx)
    {:ctx ctx
     :steps (cond-> [(if key-stored? :stored-key :key)]
              (nil? (:dir situation)) (conj :data)
              (and (:offers-service? situation) brew?) (conj :service))
     :at 0
     :answers (when-let [d (:dir situation)] {:dir d})}))

(defn current
  "The step a state is on: :key, :data or :service, or nil when it has
  stopped (a notice, or done)."
  [{:keys [steps at blocked done]}]
  (when-not (or blocked done) (get steps at)))

(defn done? [state] (boolean (:done state)))

(defn suggestion
  "The folder an empty answer to the :data step takes."
  [{:keys [ctx]}]
  (:suggested ctx))

(def ^:private choices
  [{"value" "yes" "label" "Yes, keep relay running"}
   {"value" "no" "label" "No, only while relay-tui is open"}])

(defn screen
  "What a client draws for a state, as JSON-ready data with string keys.
  \"ask\" is what is asked: kind \"secret\" (typed, never shown),
  \"text\" with a \"suggestion\" that an empty answer takes, \"choice\"
  with \"options\" and the \"default\" it starts on, \"continue\" (a notice
  relay waits on: Enter sends the answer \"ok\"), or \"none\" (a notice
  that ends first run's screen). \"problem\" is why the last answer was
  refused."
  [{:keys [ctx blocked done] :as state} problem]
  (let [{:keys [home suggested]} ctx
        of (count (:steps state))
        base (fn [m] (cond-> (merge {"n" (inc (:at state)) "of" of} m) problem (assoc "problem" problem)))]
    (cond
      blocked
      {"step" "blocked" "title" "relay cannot set itself up yet"
       "lines" [blocked] "ask" {"kind" "none"} "done" false}
      done
      {"step" "done" "title" "relay is ready" "lines" (vec (:lines done))
       "ask" {"kind" "none"} "done" true}
      :else
      (case (current state)
        :key
        (base {"step" "key" "title" "Your Anthropic API key" "done" false
               "lines" (cond-> ["relay talks to Claude through your own Anthropic account, so it needs your API key."
                        "Paste it below. relay checks that it works, then keeps it in your Mac's login keychain. It is never written to a file or shown again."
                        "If you have no key yet, make one at console.anthropic.com."]
                         ;; A folder that was given, not asked for, is shown, so it is plain where relay will write.
                         (get-in ctx [:situation :dir])
                         (conj (str "relay will keep its files in " (tilde home (get-in ctx [:situation :dir])) ".")))
               "ask" {"kind" "secret" "label" "API key"}})
        :stored-key
        (base {"step" "stored-key" "title" "Your Anthropic API key" "done" false
               "lines" ["relay found the key you gave it before, in your Mac's login keychain. Press Enter and relay checks that it still works."]
               "ask" {"kind" "continue"}})
        :data
        (base {"step" "data" "title" "Where to keep your data" "done" false
               "lines" ["relay keeps everything it knows in one folder of plain files. A folder of its own works best, and nothing in it is ever deleted."
                        "Enter takes the suggestion."]
               "ask" {"kind" "text" "label" "Folder" "suggestion" (tilde home suggested)}})
        :service
        (base {"step" "service" "title" "Keep relay running?" "done" false
               "lines" ["relay can keep running in the background, started for you at login. Routines run on their schedule, and your chats keep going after you close relay-tui."
                        "If you say no, relay runs only while relay-tui is open, and chats end when you close it."]
               "ask" {"kind" "choice" "label" "Background" "options" choices "default" "no"}})))))

;; --- answering

(defn plan
  "What the end of a first run writes, from the state's answers:
  {:dir :relay-edn :config-edn} (:config-edn nil when the config file
  is left alone), or {:problem s} when the settings relay would write
  are refused by relay's own reading of them."
  [{:keys [ctx answers]}]
  (let [{:keys [zone agentloop relay-tui situation]} ctx
        dir (:dir answers)
        settings {:timezone zone
                  :default-harness :agentloop
                  :harnesses {:agentloop (cond-> {:kind :agentloop :provider "anthropic"
                                                  :model (get setup/default-models "anthropic")
                                                  :effort "medium"
                                                  :api-key-command (setup/key-command "anthropic")}
                                           agentloop (assoc :bin agentloop))}
                  :messages {:channels {} :routes []}
                  :client (when relay-tui [relay-tui])
                  :web nil}
        text (setup/render settings (str dir "/webtool.json"))]
    (try
      (config/resolve-config (edn/read-string text))
      {:dir dir :relay-edn text
       :config-edn (when (:writes-config? situation) (str (pr-str {:data dir}) "\n"))}
      (catch Exception e {:problem (str "relay could not make settings it accepts: " (ex-message e))}))))

(defn- finish
  "The effect that ends a first run, or the problem with its plan."
  [state service?]
  (let [p (plan state)]
    (if (:problem p)
      {:state state :problem (:problem p)}
      {:state state :effect {:effect :finish :plan p :service? service?}})))

(defn- after
  "What follows a step that was answered: the next question, or the end."
  [state]
  (let [at (inc (:at state))]
    (if (< at (count (:steps state)))
      {:state (assoc state :at at)}
      (finish state false))))

(defn done-lines
  "What the last screen says, from how the service step went: nil (it was
  not asked), :started, :declined, or {:problem s}."
  [service]
  (concat
   ["Your steward is set up, and relay is ready to talk."]
   (cond
     (= :started service)
     ["relay is running in the background now: routines run on their schedule, and chats keep going when you close relay-tui."]
     (= :declined service)
     ["relay runs only while relay-tui is open, so chats end when you close it."]
     (map? service)
     [(str "relay could not start the background service (" (:problem service)
           "), so it runs only while relay-tui is open.")])
   ["Press Enter to start."]))

(defn submit
  "Applies `value`, the answer to the question named `step`. An answer to
  a question that is not being asked (it arrived late) is refused, so it
  cannot answer the next one. Returns {:state s :problem p :effect e}."
  [state step value]
  (let [now (current state)]
    (cond
      (or (:blocked state) (done? state)) {:state state}
      (not= (some-> now name) (str step))
      {:state state :problem "That question is no longer being asked."}
      :else
      (case now
        :key (if-let [p (key-problem value)]
               {:state state :problem p}
               {:state state :effect {:effect :check-key :key (clean-key value)}})
        :stored-key {:state state :effect {:effect :read-key}}
        :data (let [typed (if (str/blank? value) (suggestion state) value)
                    path (expand-path (get-in state [:ctx :home]) typed)]
                (if path
                  {:state state :effect {:effect :inspect-dir :path path}}
                  {:state state :problem "Give a full path, such as ~/relay."}))
        :service (case value
                   "yes" (finish state true)
                   "no" (finish state false)
                   {:state state :problem "Choose yes or no."})))))

(defn settle
  "Carries on from an effect's result, which the shell got by doing it:
  {:ok true}, {:problem s}, {:kind k} for :inspect-dir, or {:ok true
  :service s} for :finish."
  [state {:keys [effect path] :as e} result]
  (case effect
    :check-key (if (:ok result)
                 {:state state :effect {:effect :store-key :key (:key e)}}
                 {:state state :problem (:problem result)})
    :read-key (cond
                (:ok result) (after state)
                (:rejected result) {:state (merge state (blocked key-stored-notice))}
                :else {:state state :problem (:problem result)})
    :store-key (if (:ok result) (after state) {:state state :problem (:problem result)})
    :inspect-dir (if-let [p (dir-problem (:kind result))]
                   {:state state :problem p}
                   (after (assoc-in state [:answers :dir] path)))
    :finish (if (:ok result)
              {:state (assoc state :done {:lines (done-lines (or (:service result)
                                                                      ;; asked, and not started: the answer was no
                                                                      (when (some #{:service} (:steps state)) :declined)))})}
              {:state state :problem (:problem result)})))

;; --- the main screen of a new setup

(defn home
  "How the main screen starts, from relay's state, as `_relay/roles`
  sends it: {:alone? :welcome}. relay is alone when the steward is the
  only role, it has at most one conversation and no task, and nothing
  is on the board or on a page: the sidebar then has nothing to list,
  and the client draws only the conversation. The welcome is shown until
  the first turn. `facts` is {:main-role :roster :threads :pages :cards}
  (the counts of pages and board cards), `welcome` the lines of its text."
  [{:keys [main-role roster threads pages cards]} welcome]
  (let [alone? (boolean (and (= 1 (count roster))
                             (= main-role (:id (first roster)))
                             (zero? (or pages 0))
                             (zero? (or cards 0))
                             (<= (count threads) 1)
                             (every? #(and (= :conversation (:kind %)) (= main-role (:role %))) threads)))
        fresh? (every? #(zero? (or (:turns %) 0)) threads)]
    {:alone? alone? :welcome (when (and alone? fresh?) (vec welcome))}))

(defn home-wire
  "`home` as `_relay/roles` sends it."
  [{:keys [alone? welcome]}]
  {"alone" alone? "welcome" welcome})

(defn welcome-lines
  "The welcome's lines from its text: one paragraph a line, blank lines
  dropped. The text is relay's, in resources/welcome.txt."
  [text]
  (vec (remove str/blank? (map str/trim (str/split-lines (str text))))))
