(ns relay.thread-files
  "The edges of relay's threads: reading a thread's run from disk, and
  naming a conversation with one model call. relay.threads decides what a
  thread is and what a client is sent of it; this reads the files and runs
  the harness, and the serve shell calls it.

  Naming goes through the harness, relay's one way to a model: a request
  with no tools, run as any wake is, so the model, the key and the
  provider are the ones the role already has, and a test stands in for
  the model with a `:script` harness (no test calls a live model)."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [relay.core :as core]
            [relay.dispatch :as dispatch]
            [relay.harness :as harness]
            [relay.inbound :as inbound]
            [relay.threads :as threads]
            [relay.tools :as tools]
            [relay.traces :as traces]
            [relay.week :as week]))

;; --- reading

(def max-run-bytes
  "The most a run's files may hold, in all, for relay to read them whole
  for a client. A larger one is not shown."
  (* 8 1024 1024))

(defn- run-rows
  "The run files of a thread's wake that exist, in order: each {:file}."
  [data-dir wake]
  (if (:chat wake)
    (traces/existing-runs data-dir (assoc wake :sessions (threads/session-ids wake)))
    (let [f (str (fs/path data-dir "runs" (:role wake) (str (:id wake)) "transcript.jsonl"))]
      (when (fs/regular-file? f) [{:file f}]))))

(defn parsed-run
  "A thread's run, its entries parsed, every file it has in order."
  [data-dir wake]
  (vec (mapcat #(week/parse-transcript (slurp (:file %))) (run-rows data-dir wake))))

(defn read-thread
  "What `_relay/threads/read` answers for the thread with this id (the
  wake's, as text): {:entries [...]} (relay.threads/entries), or {:problem
  text}. A thread whose run files are not there has no entries."
  [{:keys [data-dir]} state id]
  (let [wake (when (and (string? id) (re-matches #"[0-9]{1,15}" id))
               (get-in state [:wakes (parse-long id)]))]
    (cond
      (not wake) {:problem (str "There is no thread " (pr-str id) ".")}
      (> (transduce (map #(fs/size (:file %))) + 0 (run-rows data-dir wake)) max-run-bytes)
      {:problem "That thread's record is too large to show."}
      :else {:entries (threads/entries (parsed-run data-dir wake) (threads/outside? wake))})))

;; --- naming

(def naming-instructions
  "What the model is told to name a conversation."
  (str "You name conversations. Given how one begins, reply with a title for it of at most six "
       "words, in the language it is in, and nothing else: no quotes, no full stop, no label."))

(defn exchange-prompt
  "The prompt that names a conversation, from its first exchange (the
  operator's first message and the role's first reply), each cut short."
  [{:keys [user assistant]}]
  (let [cut #(let [s (str %)] (if (> (count s) 600) (str (subs s 0 600) "…") s))]
    (str "The operator wrote:\n\n" (cut user) "\n\nThe role replied:\n\n" (cut assistant)
         "\n\nTitle:")))

(defn- text-of [parts]
  (str/join "\n" (keep #(when (and (= "text" (:type %)) (not (str/blank? (:text %)))) (:text %)) parts)))

(defn first-exchange
  "The first message the operator sent and the first reply, as {:user
  :assistant}, from a run's parsed entries; either is nil when it has
  none."
  [parsed]
  (let [msgs (for [{:keys [type message]} parsed :when (= "message" type)] (:message message))
        text-of-role (fn [role] (some #(when (and (= role (:role %)) (seq (text-of (:parts %)))) (text-of (:parts %))) msgs))]
    {:user (text-of-role "user") :assistant (text-of-role "assistant")}))

(defn last-assistant-text
  "The last thing the model said in a run's parsed entries, or nil."
  [parsed]
  (some (fn [{:keys [type message]}]
          (when (and (= "message" type) (= "assistant" (get-in message [:message :role])))
            (not-empty (text-of (get-in message [:message :parts])))))
        (reverse parsed)))

(defn naming-request
  "The harness request that names a conversation: the role's own harness
  and model, no tools, the exchange as the prompt. Pure but for the
  paths it is given."
  [{:keys [config]} state wake run-dir exchange]
  (let [role (core/role state (:role wake))
        harness-name (core/harness-of state config (:role wake))
        h (get-in config [:harnesses (keyword harness-name)])
        labels (core/session-labels-bound state config (:role wake))]
    {:harness h :harness-name harness-name :role role
     :model (or (:model role) (:model h))
     :system-prompt naming-instructions
     :prompt (exchange-prompt exchange)
     :tools [] :tool-command []
     :policy (tools/policy [] labels {:public? (core/public-role? config (:role wake))})
     :run-dir (str run-dir)
     :session-dir (str (fs/path run-dir "sessions"))
     :resume nil
     :timeout-ms 60000}))

(defn name-conversation!
  "Names the conversation of wake `wake-id` from its first exchange, once:
  one harness run with no tools, its answer recorded as thread/named with
  the labels the conversation could hold, and what it cost as
  thread/naming-spent, which the week's spend counts. Returns the events appended, or
  nil when there was nothing to name it from, the conversation already has
  a name, or the model gave none. A failed run names nothing and is
  reported on stderr."
  [{:keys [data-dir config] :as sys} wake-id]
  (let [state (inbound/current-state sys)
        wake (get-in state [:wakes wake-id])]
    (when (and (:chat wake) (not (:name wake)))
      (let [{:keys [user assistant] :as ex} (first-exchange (parsed-run data-dir wake))]
        (when (and user assistant)
          (let [run-dir (fs/path data-dir "runs" (:role wake) "naming" (str wake-id))
                _ (fs/create-dirs run-dir)
                request (naming-request sys state wake run-dir ex)
                report (dispatch/run-harness! sys request)
                said (or (some-> (:transcript report) str (#(when (fs/regular-file? %) (slurp %)))
                                 week/parse-transcript last-assistant-text)
                         (when (and (= "script" (some-> (get-in request [:harness :kind]) clojure.core/name))
                                    (= "ran" (:outcome report)) (not (:crashed report)))
                           (:said report)))]
            ;; The call cost money whether or not it gave a title.
            (inbound/submit! sys {:type :thread/name-spent :actor core/dispatcher
                                  :args {:wake wake-id :outcome (:outcome report)
                                         :cost-usd (:cost-usd report) :usage (:usage report)}})
            (if (str/blank? said)
              (do (binding [*out* *err*]
                    (println "relay could not name conversation" wake-id "(the model gave no title)."))
                  nil)
              (inbound/submit! sys {:type :thread/name :actor core/dispatcher
                                    :args {:wake wake-id :name said
                                           :labels (get-in request [:policy :labels])}}))))))))
