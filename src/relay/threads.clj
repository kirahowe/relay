(ns relay.threads
  "Threads: everything a role has been doing that the operator can open,
  read from the state alone, the way every client of relay shows it. Pure:
  the state and the time come in, data comes out, and nothing here is a
  layout or a key. A client only shows and navigates these, so the native
  apps get the same list (decision 15).

  A thread is one of two kinds.

    conversation  a chat wake: the operator talks with the role in it,
                  and it has its own session. Several may be open at once.
                  Its name is the title relay made of its first exchange
                  (thread/named), nil until then.
    task          any other wake: work the role did that the operator did
                  not start by talking, from a memo (of another role, or
                  of the operator's own) or a routine. It is read-only
                  everywhere: nothing can be sent into it. Its name is the
                  memo's subject or the routine's name, and it says who
                  asked.

  A thread retires when it has had no new turn for 14 days (retired?): it
  leaves the sidebar, and a client lists it under \"older\". Retiring is
  a fact about the log and the clock, nothing is deleted or rewritten, and
  a thread the operator reopens (thread/reopened) counts from then. A
  task or a turn that is running never retires.

    threads      every thread of every active role, retired ones
                 included, grouped by role in `relay roles` order; within
                 a role the conversations come first, latest first, then
                 the tasks, latest first.
    retired?     whether a thread is retired as of a time.
    wire         the threads as JSON-ready data with string keys, every
                 name made ready to show (relay.text/safe-line), since a
                 memo's subject or a conversation's title may hold outside
                 text. A client never shows a name relay did not send."
  (:require [cheshire.core :as json]
            [clojure.string :as str]
            [relay.core :as core]
            [relay.text :as text])
  (:import (java.time Duration Instant)))

(def retire-after
  "How long a thread may go without a new turn before it retires."
  (Duration/ofDays 14))

(def max-per-role
  "The most threads of one role that are sent. The newest are kept; the
  rest stay in the log."
  200)

(defn- later [^Instant a ^Instant b]
  (cond (nil? a) b (nil? b) a (.isAfter a b) a :else b))

;; --- a conversation

(defn conversation
  "A conversation thread from its wake."
  [state {:keys [id role status turn turns turns-ended seen started-at last-activity reopened-at
                 name name-labels turn-session sessions]}]
  {:id id :kind :conversation :role role
   :name name :name-labels (or name-labels [])
   :state (if (= :running status) :live :ended)
   :started-at started-at
   :last-activity (later (or last-activity started-at) reopened-at)
   :turn (if (= :running turn) :running :idle)
   :turns (or turns 0)
   :unread? (> (or turns-ended 0) (or seen 0))
   :session (or (peek (vec sessions)) turn-session)
   :labels (core/role-labels state role)})

;; --- a conversation's sessions

(def ^:private session-id-pattern #"[A-Za-z0-9][A-Za-z0-9._-]*")

(defn session-ids
  "The sessions a conversation's wake used, in order, for finding its
  files: those it recorded when it ended, else the one its last turn ran
  in. Only an id agentloop could have made, never one that names a path."
  [{:keys [sessions turn-session]}]
  (->> (or (seq sessions) [turn-session])
       (filter #(and (string? %) (re-matches session-id-pattern %) (not (str/includes? % ".."))))
       distinct
       vec))

;; --- a task

(defn asked-by
  "Who asked for a task, from its first memo: {:kind :name :labels}, :kind
  being :routine, :operator, :role or :outside. :name is the routine's
  name, the role's title or the sender as the memo named it; the operator
  has none."
  [state memo]
  (let [{:keys [from routine labels]} memo
        sender (core/role state from)]
    (cond
      routine {:kind :routine :name routine
               :labels (core/union labels (core/routine-labels state from routine))}
      (= core/operator from) {:kind :operator :name nil :labels []}
      sender {:kind :role :name (:title sender) :labels (core/role-labels state from)}
      :else {:kind :outside :name (str from) :labels (core/union labels)})))

(defn task
  "A task thread from its wake."
  [state {:keys [id role status memos note started-at ended-at reopened-at]}]
  (let [m (some #(core/memo state %) memos)
        asked (if m (asked-by state m) {:kind :operator :name nil :labels []})
        title (cond (:routine m) (:routine m)
                    (some? (:subject m)) (:subject m)
                    (seq note) note
                    :else "wake")]
    {:id id :kind :task :role role
     :name title :name-labels (if m (core/union (:labels m) (:labels asked)) [])
     :state (if (= :running status) :running :done)
     :started-at started-at
     :last-activity (later (or ended-at started-at) reopened-at)
     :asked-by asked
     :labels (core/role-labels state role)}))

;; --- retiring

(defn retired?
  "Whether a thread has retired as of `now`: nothing running, and its last
  activity (its last turn, a task's end, or when it was reopened) is at
  least retire-after ago. Pure in the thread and the time."
  [{:keys [state turn last-activity]} ^Instant now]
  (boolean
   (and last-activity
        (not= :running state)
        (not= :running turn)
        (not (.isBefore now (.plus ^Instant last-activity ^Duration retire-after))))))

;; --- the list

(defn- by-latest
  "Threads newest first: by last activity, then by id."
  [threads]
  (sort-by (juxt (comp - #(.toEpochMilli ^Instant (:last-activity %))) (comp - :id)) threads))

(defn of-role
  "A role's threads as of `now`, each with :retired?: its conversations,
  then its tasks, each latest first, at most max-per-role."
  [state now role-id]
  (let [wakes (filter #(= role-id (:role %)) (vals (:wakes state)))
        {chats true others false} (group-by (comp boolean :chat) wakes)
        convs (by-latest (map #(conversation state %) chats))
        tasks (by-latest (map #(task state %) others))]
    (->> (concat convs tasks)
         (take max-per-role)
         (mapv #(assoc % :retired? (retired? % now))))))

(defn threads
  "Every thread of every active role as of `now`, role by role in `relay
  roles` order."
  [state now]
  (vec (mapcat #(of-role state now %) (core/active-role-ids state))))

;; --- the wire form

(defn- text-of [labels s] (when (some? s) (text/safe-line labels s)))

(defn wire-asked-by
  "Who asked, as a client is sent it: {\"kind\" \"name\"}, the name ready
  to show, nil for the operator."
  [{:keys [kind name labels]}]
  {"kind" (clojure.core/name kind)
   "name" (text-of labels name)})

(defn wire-thread
  "A thread as JSON-ready data with string keys. Times are ISO-8601
  instants; the id is the wake's, as text. A conversation says its session
  (nil before its first turn), turn, turns and whether a reply is unread;
  a task says who asked."
  [{:keys [id kind role name name-labels state started-at last-activity retired?
           turn turns unread? session asked-by]}]
  (cond-> {"id" (str id)
           "kind" (clojure.core/name kind)
           "role" role
           "name" (text-of name-labels name)
           "state" (clojure.core/name state)
           "startedAt" (str started-at)
           "lastActivity" (str last-activity)
           "retired" (boolean retired?)}
    (= :conversation kind) (assoc "sessionId" session
                                  "turn" (clojure.core/name turn)
                                  "turns" turns
                                  "unread" (boolean unread?))
    (= :task kind) (assoc "askedBy" (wire-asked-by asked-by))))

(defn wire
  "The threads as `_relay/threads` sends them: {\"threads\" [Thread]}."
  [threads]
  {"threads" (mapv wire-thread threads)})

;; --- reading a thread

;; A thread's transcript is the run agentloop kept: a task's transcript.jsonl,
;; a conversation's session file. Its entries are read at the edge and come
;; in here parsed (relay.week/parse-transcript). What a client is sent is a
;; short list of what happened, never the entries themselves:
;;
;;   {"kind" "given" "text"}            what the role was given: a prompt, or
;;                                      a message the operator typed
;;   {"kind" "said" "text"}             what the role sent back
;;   {"kind" "call" "id" "tool" "text"} a tool call: its id, its name, and its input
;;                                      as the model wrote it (a search's
;;                                      query, a fetch's address)
;;   {"kind" "result" "id" "tool" "text" "error"}
;;                                      what the call returned; its id is the
;;                                      call's, so a client pairs the two by
;;                                      it, never by their order (calls made
;;                                      together are answered in any order)
;;   {"kind" "refused" "tool" "text"}   a call relay's policy refused, and why
;;   {"kind" "gap" "skipped"}           entries left out of the middle
;;
;; Every text is made inert when the thread may hold outside text
;; (relay.text/conversation-text, as a conversation's text is): its links
;; broken, its hidden characters shown. Whether it may is the labels the
;; thread's wake ended with, and for a wake still running, or one whose
;; labels are not known, it may. A call's input is the model's own JSON, so
;; it is made inert the same way. Nothing here can send anything into a
;; thread: reading is all there is.

(def max-entries
  "The most entries a read sends: the first head-entries and the rest from
  the end, with a gap between."
  400)

(def head-entries 40)

(def max-text
  "The longest a text in an entry is, in characters, before it is cut at a
  word."
  4000)

(defn- clip
  "Text cut at a space to at most max-text characters, with an ellipsis."
  [s]
  (let [s (str s)]
    (if (<= (count s) max-text)
      s
      (let [cut (subs s 0 max-text)
            at-word (str/replace cut #"\s+\S*$" "")]
        (str (if (str/blank? at-word) cut at-word) "…")))))

(defn- inert [outside? s]
  (let [s (clip s)]
    (if outside? (text/conversation-text s) s)))

(defn outside?
  "Whether a thread's text may hold outside text: the labels its wake
  ended with say so, or relay was never told them."
  [wake]
  (let [ls (:labels wake)]
    (or (not= :ended (:status wake)) (empty? ls) (text/contaminated? ls)
        (not (every? string? ls)))))

(defn- input-text
  "A call's input as one line of JSON, as the model wrote it."
  [input]
  (try (json/generate-string input) (catch Exception _ (str input))))

(defn- message-entries
  "A message's entries, their texts as the run holds them (not yet inert)."
  [{:keys [role parts]}]
  (for [{:keys [type text tool_call]} parts
        :let [e (cond
                  (and (= "text" type) (= "user" role)) {"kind" "given" "text" text}
                  (and (= "text" type) (= "assistant" role)) {"kind" "said" "text" text}
                  (and (= "tool_call" type) (map? tool_call))
                  {"kind" "call" "id" (some-> (:id tool_call) str) "tool" (:name tool_call)
                   "text" (input-text (:input tool_call))})]
        :when (and e (not (str/blank? (get e "text"))))]
    e))

(defn- trim
  "The first head-entries and the rest from the end, with a gap between,
  once there are more than max-entries."
  [all]
  (if (<= (count all) max-entries)
    all
    (let [tail (- max-entries head-entries 1)]
      (-> (subvec all 0 head-entries)
          (conj {"kind" "gap" "skipped" (- (count all) head-entries tail)})
          (into (subvec all (- (count all) tail)))))))

(def ^:private text-fields ["id" "tool" "text"])

(defn entries
  "What a client is sent of a run: its parsed entries as the list above,
  the middle left out past max-entries. `outside?` says whether to make
  the texts inert (see outside?). Which entries are sent is decided before
  any text is made inert, so a long run costs no more than the entries
  that are sent."
  [parsed outside?]
  (let [tools (into {} (for [{:keys [type message]} parsed
                             :when (= "message" type)
                             {:keys [tool_call]} (get-in message [:message :parts])
                             :when (map? tool_call)]
                         [(:id tool_call) (:name tool_call)]))
        all (vec
             (mapcat
              (fn [{:keys [type message decision tool_result]}]
                (case type
                  "message" (message-entries (:message message))
                  "decision" (when (= "deny" (:verdict decision))
                               [{"kind" "refused" "tool" (:tool decision)
                                 "text" (or (:reason decision) "")}])
                  "tool_result" (let [{:keys [call_id content is_error]} (:result tool_result)]
                                  [{"kind" "result" "id" (some-> call_id str) "tool" (get tools call_id)
                                    "text" content "error" (boolean is_error)}])
                  nil))
              parsed))]
    (mapv (fn [e]
            (reduce (fn [e k] (if (some? (get e k)) (update e k #(inert outside? %)) e))
                    e text-fields))
          (trim all))))
