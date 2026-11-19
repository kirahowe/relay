(ns relay.roster
  "The roster: each active role with what it is doing now, the way every
  client of relay shows it. It is read from the state alone, so it holds
  nothing the log does not, and it carries data, never layout or text a
  client must show as it is.

    roster  each active role, the main role first and the rest in
            `relay roles` order:
              {:id :title :labels :main? :reach :working? :conversation}
            :main? says it is the main role (relay.config/main-role), the
            one that coordinates the others. :reach says what the role can
            touch: :house (it reads the operator's things and sends nothing
            out), :public (it never sees anything private) or :web (public,
            with a tool that reaches the internet). How to show either is
            the client's.
            :labels are those of the role's id and title, which is all
            the roster shows of the role. :working? says a wake of the
            role works through its memos. :conversation is nil, or the
            role's open conversation:
              {:wake :session :opened-at :last-activity :turn :turns
               :unread?}
            :session is the ACP session its last turn ran in (nil before
            its first), :turn is :idle or :running, :turns counts the
            turns started, and :unread? says a turn ended after the last
            one the operator saw.
    wire    the roster as JSON-ready data, every role in the form
            `_relay/roles` sends."
  (:require [relay.config :as config]
            [relay.core :as core]
            [relay.text :as text]))

(defn conversation
  "A role's open conversation as the roster shows it, or nil."
  [state role-id]
  (when-let [{:keys [id turn-session started-at last-activity turn turns turns-ended seen]}
             (core/open-conversation state role-id)]
    {:wake id
     :session turn-session
     :opened-at started-at
     :last-activity (or last-activity started-at)
     :turn (if (= :running turn) :running :idle)
     :turns (or turns 0)
     :unread? (> (or turns-ended 0) (or seen 0))}))

(defn reach
  "What a role can touch, from the config: :web for a public role with an
  :egress tool, :public for any other public role, else :house."
  [cfg id]
  (cond
    (not (config/public? cfg id)) :house
    (some #(= :egress (get-in cfg [:tools % :class])) (config/role-tools cfg id)) :web
    :else :public))

(defn entry
  "One role as the roster shows it."
  [state cfg id]
  (let [{:keys [title id-labels title-labels]} (core/role state id)]
    {:id id
     :title title
     :labels (core/union id-labels title-labels)
     :main? (= id (config/main-role cfg))
     :reach (reach cfg id)
     :working? (some? (core/working-wake state id))
     :conversation (conversation state id)}))

(defn roster
  "Each active role with what it is doing as of the state, the main role
  first. The time is taken so that a status that depends on it can join
  without changing the callers; none does yet."
  [state cfg _now]
  (let [es (mapv #(entry state cfg %) (core/active-role-ids state))]
    (into (filterv :main? es) (remove :main? es))))

;; --- the wire form

(defn wire-role
  "A roster entry as JSON-ready data with string keys. Times are ISO-8601
  instants; the wake id stays relay's own. The title is ready to show, as
  a card's text is (relay.text/safe-line): a role an outsider steered
  may have written it (relay#120)."
  [{:keys [id title labels main? reach working? conversation]}]
  {"id" id
   "title" (text/safe-line labels title)
   "labels" (vec labels)
   "main" (boolean main?)
   "reach" (name (or reach :house))
   "working" (boolean working?)
   "conversation" (when-let [{:keys [session opened-at last-activity turn turns unread?]} conversation]
                    {"sessionId" session
                     "openedAt" (str opened-at)
                     "lastActivity" (str last-activity)
                     "turn" (name turn)
                     "turns" turns
                     "unread" (boolean unread?)})})

(defn wire
  "The roster as `_relay/roles` sends it: {\"roles\" [Role]}."
  [roster]
  {"roles" (mapv wire-role roster)})
