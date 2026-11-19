(ns relay.core
  "relay's rules, with no I/O. Two functions carry them:

    evolve  folds one event into the state. The state is nothing more than
            the events folded in order, so it can always be rebuilt from
            the log, and replay must never consult anything but the event:
            not the clock and not the config.
    decide  takes the state and a command and returns the events the command
            produces, or throws a rejection saying why it cannot be done.
            Anything that depends on config or the clock is worked out here
            and written into the events.

  Entity ids are the seq of the event that created them: memo 42 is the
  memo that event 42 sent."
  (:require [clojure.string :as str]
            [relay.cards :as cards]
            [relay.places :as places]
            [relay.config :as config]
            [relay.digest :as digest]
            [relay.ics :as ics]
            [relay.eventkit :as eventkit]
            [relay.ics-feed :as ics-feed]
            [relay.ingest :as ingest]
            [relay.mailbox :as mailbox]
            [relay.messages :as messages]
            [relay.provenance :as provenance]
            [relay.schedule :as schedule]
            [relay.search :as search]
            [relay.skills :as skills]
            [relay.spend :as spend]
            [relay.surfaces :as surfaces]
            [relay.text :as text])
  (:import (java.time Duration Instant LocalDate LocalDateTime ZoneId)
           (java.time.format DateTimeFormatter)))

(def operator cards/operator)
(def dispatcher "dispatcher")
(def reserved-ids config/reserved-role-ids)

(def private-label
  "Seen the operator's private data. Reading the text of anything relay
  keeps (a memo, fact, doc, note or journal entry) adds it."
  "private")
(def contaminated-label
  "Seen something an outsider could have written."
  "contaminated")
(def label-names #{private-label contaminated-label})

(defn known-label?
  "Whether relay takes a label: private, contaminated, or one naming
  where something came from (relay.ingest/source-label?, such as
  mail:stranger@example.com), in agentloop's label charset. Any other
  name could only be a mistake, so it is refused rather than dropped."
  [l]
  (boolean (or (label-names l) (ingest/source-label? l))))

(def entry-points
  "Where something enters relay, and the labels it enters with (I5).
  Trust follows the hand that brought it in: what the operator types,
  pastes or attaches, at the command line, in a conversation (a prompt or
  a resource in it) or in a mail from their own verified address, is
  theirs and enters trusted. What an ingestor or a scout brings in by
  itself enters contaminated. A tool's result enters with the labels
  relay.edn gives the tool, which the operator chose for it; anything a
  session writes carries the union of what it read."
  {:command-line [] :conversation [] :operator-mail []
   :ingestor [contaminated-label] :scout [contaminated-label]})

(defn entry-labels
  "The labels of what enters relay at `entry` (entry-points), or for a
  tool's result, {:tool labels}, the labels relay.edn gives the tool.
  Throws for anything else, so a new way in must be given its labels."
  [entry]
  (cond
    (contains? entry-points entry) (get entry-points entry)
    (and (map? entry) (sequential? (:tool entry))) (vec (sort (distinct (:tool entry))))
    :else (throw (ex-info (str "relay does not know the entry point " (pr-str entry) ".") {:entry entry}))))

(defn union
  "Labels as relay keeps them: the distinct names of all the given
  collections, sorted, in a vector, so a state survives a JSON round trip."
  [& colls]
  (vec (sort (distinct (apply concat colls)))))

(defn content-labels
  "The labels of relay content: its writers' labels and private."
  [& colls]
  (apply union [private-label] colls))

(defn private? [labels] (boolean (some #{private-label} labels)))

(defn remove-private
  "`labels` without private: for text made public as written, which keeps
  the rest of its provenance."
  [labels]
  (union (remove #{private-label} labels)))

(defn item-labels
  "What reading one item of relay content (a memo, a version of a fact or
  doc, a note, a journal entry, a routine) adds: its writers' labels, and
  private unless the item is public. A public item was written by the
  operator with --public or by a public role's session, and its labels
  never hold private."
  [item & colls]
  (if (:public item)
    (apply union (:labels item) colls)
    (apply content-labels (:labels item) colls)))

(defn sources-of
  "The sources (relay.provenance) of what the event `seq` wrote: those it
  recorded, or, for an event that recorded none (one an ingestor or the
  dispatcher wrote, or one an older relay wrote), what its `labels` name,
  which says at least as much."
  [state seq labels]
  (if-let [s (get-in state [:sources seq])]
    s
    (provenance/sources labels)))

(defn event-sources
  "The sources an event carries (sources-of), read from the event itself
  as evolve folds it."
  [{:keys [sources labels]}]
  (if (sequential? sources) (vec sources) (provenance/sources labels)))

(defn note-collects?
  "Whether relay.edn has a daily note, which collects what can wait: new
  GitHub items from people and sources relay cannot check go into it
  rather than out at once."
  [config]
  (some? (digest/at-time config)))

(def harness-outcomes
  "How a wake's harness run ended. Only \"ran\" means the role got to work;
  the others are the harness's own failures and count against no memo."
  #{"ran" "limited" "unreachable" "needs-attention"})

(def empty-state
  {:roles {} :memos {} :routines {} :wakes {} :dead-letters {} :harnesses {}
   :messages {} :guards {} :facts {} :notes {} :journals {} :docs {} :cards {} :places places/empty-places :calendar {}
   ;; Calls to files_move, by the seq of their files/moving event: what
   ;; each moved, and what has been undone (relay.files).
   :moves {}
   ;; Writes by the file-writing tool, by the seq of their edit/writing
   ;; event: what each changed and whether it was undone (relay.edit).
   :edits {}
   ;; Calls to the reminder tools, by the seq of their reminders/changing
   ;; event, and the undos of reminder changes asked for and not done yet,
   ;; by the change's seq (relay.reminders).
   :reminder-calls {} :reminder-reverts {}
   ;; What each settled undo of a reminder change did, by the change's
   ;; seq: {:lines [...] :partial bool}. Partial when it left a field alone.
   :reminder-outcomes {}
   ;; Every title or notes text a session that had read outside text asked
   ;; to write into a reminder, with that write's outside labels and
   ;; sources. Folded from reminders/changing, recorded before the binary
   ;; runs, and never shrunk (relay.eventkit/note-outside).
   :reminder-outside {}
   ;; Each ingest source's record: what it has brought in, by key and
   ;; version, where it got to, whether it is failing, and for a
   ;; calendar or reminders source what it showed last (:snapshot, as
   ;; plain data, at :snapshot-at).
   :ingest {}
   ;; What roles prepared with edit tools for the operator (relay.ready),
   ;; and the calls they came from, so a transcript read twice records once.
   :prepared {} :prepared-calls {}
   ;; Every change to how a role works (a skill, a routine, a note, a
   ;; role), oldest first, with what it replaced, so the daily note can
   ;; flag one and the operator can undo it (relay.digest).
   :recipe-changes []
   ;; The seq of the latest change to each thing, by recipe-key, so each
   ;; change records the one before it.
   :recipe-last {}
   ;; The last daily note, {:date :seq}; the parts a role wrote for the
   ;; next one, by part; the suggestions the operator turned down, by
   ;; key; and new GitHub items from people, for the tick's push.
   :daily {} :daily-parts {} :dismissed {} :github-news []
   ;; Offers of help in the note the operator said no to, by key (the
   ;; item stays; its offer does not come back), and what came of offers
   ;; the note's writer followed up, by the item's key.
   :declined {} :offer-outcomes {}
   ;; Every label any event has carried, which bounds what a session that
   ;; could read anything in relay may have seen.
   :seen-labels []
   ;; The sources of the events that recorded theirs, by seq: the outside
   ;; text the session that wrote each one read directly in its wake
   ;; (relay.provenance), which is what the operator is shown.
   :sources {}
   ;; The live links: the addresses relay can say came from somewhere
   ;; it takes links from (the web showed one to a scout, whole, or the
   ;; operator called it safe), and the ones the operator dropped, which
   ;; no scout brings back. Text an outsider may have shaped is always
   ;; shown with every link broken; a live link in it travels beside the
   ;; text as data (relay.text/links-in).
   :links {:live #{} :dropped #{}}
   ;; When the log began, and its latest event.
   :next-seq 1 :first-at nil :last-at nil})

(defn live-links
  "The links relay can account for, which travel beside the text that
  holds them and are the only ones any channel lets the operator follow."
  [state]
  (get-in state [:links :live]))

(defn with-live
  "A message, a card or a ready item as it is handed to what shows it:
  with relay's live links under :live, so that what shows it can list
  the ones its outside text holds. Whatever shows one without them
  lists none. Nil stays nil."
  [state x]
  (when x (assoc x :live (live-links state))))

(defn- blank? [s] (or (not (string? s)) (str/blank? s)))

(defn inst ^Instant [s] (some-> s str Instant/parse))

(defn- after? [^Instant a ^Instant b] (.isAfter a b))

;; --- rejections

(defn reject!
  "Refuses a command. `reason` is a keyword a caller can act on; the message
  is for whoever sent the command. A message that quotes something relay
  keeps carries that thing's labels, which go back with it to a role.

  A refusal may also quote the call it refuses: an id, a path, a date.
  That text is the caller's own, so whatever ran the call gives every
  refusal the labels of the session that sent it (relay.tools/run-tool).
  No refusal has to be marked as quoting the call, so a new one cannot
  hand a session's text back unlabelled. A refusal that quotes nothing
  gets labels the session already holds, which costs nothing. Text that
  must carry no labels, such as the clock's, is not thrown with reject!."
  ([message] (reject! :invalid message))
  ([reason message] (reject! reason message []))
  ([reason message labels]
   (throw (ex-info message (cond-> {:relay/rejected reason}
                             (seq labels) (assoc :relay/labels (union labels)))))))

(defn rejection [e] (:relay/rejected (ex-data e)))

(defn rejection-labels
  "The labels of what a refusal's message quotes."
  [e]
  (or (:relay/labels (ex-data e)) []))

;; --- queries

(defn role [state id] (get-in state [:roles id]))
(defn active-role? [state id] (= :active (:status (role state id))))
(defn active-role-ids [state]
  (->> (vals (:roles state)) (filter #(= :active (:status %))) (map :id) sort vec))

(defn role-purpose
  "What a role is for, as `roles` lists it: the first paragraph of its
  instructions, leaving out heading lines, on one line, cut at a word to
  at most `limit` characters (400 when not given). Nil when there is none."
  ([instructions] (role-purpose instructions 400))
  ([instructions limit]
   (when-let [p (->> (str/split (str/replace (str instructions) #"(?m)^[ \t]*#+(?:[ \t].*)?$" "") #"\n\s*\n")
                     (map #(str/trim (str/replace % #"\s+" " ")))
                     (remove str/blank?)
                     first)]
     (if (<= (.codePointCount ^String p 0 (count p)) limit)
       p
       (let [cut (subs p 0 (.offsetByCodePoints ^String p 0 limit))
             at-word (str/replace cut #"\s+\S*$" "")]
         (str (if (str/blank? at-word) cut at-word) "…"))))))

(defn memo [state id] (get-in state [:memos id]))

;; A role runs at most one wake that works through its memos (dispatched,
;; or asked for by hand) and keeps up to max-open-conversations
;; conversations open with the operator, each its own session. A
;; conversation holds the role only while a turn of it runs, so a wake and
;; the conversations may be open at once, but the role still takes one turn
;; at a time: no turn starts while a wake works or another conversation's
;; turn runs, and no wake starts while a turn runs.

(def max-open-conversations
  "The most conversations a role keeps open at once. Each is a process of
  its own, so the operator ends one to open another past it."
  8)

(defn- running-wakes [state role-id]
  (->> (vals (:wakes state))
       (filter #(and (= role-id (:role %)) (= :running (:status %))))
       (sort-by :id)))

(defn working-wake
  "The role's running wake that is not a conversation, or nil."
  [state role-id]
  (first (remove :chat (running-wakes state role-id))))

(defn open-conversations
  "The role's open conversations, running wakes with :chat, oldest first."
  [state role-id]
  (filterv :chat (running-wakes state role-id)))

(defn open-conversation
  "The role's latest open conversation, the one choosing the role opens,
  or nil."
  [state role-id]
  (peek (open-conversations state role-id)))

(defn in-turn?
  "Whether a turn of a conversation runs now."
  [wake]
  (= :running (:turn wake)))

(defn busy?
  "Whether no other turn of the role's may start: a wake of it works, or
  a turn of its conversation runs. The dispatcher wakes only a role that
  is not busy."
  [state role-id]
  (boolean (or (working-wake state role-id) (some in-turn? (open-conversations state role-id)))))

(defn open?
  "Whether the role has any running wake, an idle conversation included."
  [state role-id]
  (boolean (seq (running-wakes state role-id))))


(defn unread-memos
  "Open memos to someone, oldest first."
  [state to]
  (->> (vals (:memos state))
       (filter #(and (= to (:to %)) (= :unread (:status %))))
       (sort-by :id)
       vec))

(defn dead-memos
  "Dead memos still waiting on someone to requeue them."
  [state to]
  (->> (vals (:memos state))
       (filter #(and (= to (:to %)) (= :dead (:status %)) (not (:superseded-by %))))
       (sort-by :id)
       vec))

(defn backing-off? [memo ^Instant now]
  (boolean (some-> (:retry-at memo) (after? now))))

(declare public-role? shown-to-public? memo-labels)

(defn deliverable-memos
  "Open memos to a role that it may be shown, oldest first. A public role
  is shown only public memos with nothing private in them (I3): any other
  waits, unseen, until the operator closes it. relay refuses to send one
  now, so only an older log holds such a memo."
  [state config to]
  (if (and (not= operator to) (public-role? config to))
    (filterv #(shown-to-public? % (memo-labels state %)) (unread-memos state to))
    (unread-memos state to)))

(defn waiting-memos
  "Open memos a role may be shown that are not waiting out a retry delay."
  [state config to now]
  (vec (remove #(backing-off? % now) (deliverable-memos state config to))))

(defn harness-of [state config role-id]
  (or (:harness (role state role-id)) (some-> (:default-harness config) name)))

(defn paused-until
  "When a paused harness is next tried, or nil if it is not paused now."
  [state harness ^Instant now]
  (when-let [until (get-in state [:harnesses harness :paused-until])]
    (when (after? until now) until)))

(defn recent-wakes
  "The role's wakes in the runaway window that it got to work in. A wake the
  harness failed is the harness's trouble, which has its own backoff, so it
  does not count towards the guard."
  [state role-id config ^Instant now]
  (let [since (.minus now (Duration/ofMinutes (:runaway-window-minutes config)))]
    (filter #(and (= role-id (:role %)) (after? (:started-at %) since) (not (:chat %))
                  (not (#{"limited" "unreachable" "needs-attention"} (:outcome %))))
            (vals (:wakes state)))))

(defn waiting-on-tools?
  "Whether the dispatcher leaves a role alone because its MCP tools could
  not be set up: until its retry time. A block from an older relay that
  waited for relay fresh has no retry time, and waits no longer."
  [state role-id now]
  (when-let [{:keys [retry-at]} (get-in state [:roles role-id :tools-unavailable])]
    (boolean (and retry-at (after? retry-at now)))))

(defn running-away? [state role-id config now]
  (>= (count (recent-wakes state role-id config now)) (:runaway-wakes config)))

(defn routine [state owner name] (get-in state [:routines owner name]))

(defn routine-of-memo
  "The routine a memo was a run of: memos carry the routine's name, and a
  routine belongs to the memo's recipient."
  [state owner routine-name]
  (routine state owner routine-name))

(defn active-routines [state owner]
  (->> (vals (get-in state [:routines owner]))
       (filter #(= :active (:status %)))
       (sort-by :name)))

(defn has-open-run? [state {:keys [last-memo]}]
  (= :unread (:status (memo state last-memo))))

(defn routine-due? [state config {:keys [schedule baseline] :as r} now]
  (when-let [sched (schedule/parse schedule)]
    (and (= :active (:status r))
         (schedule/due? sched baseline now (config/zone config))
         (not (has-open-run? state r)))))

(declare unwakeable-public-role?)

(defn roles-to-wake
  "The roles the dispatcher should wake now: with a memo waiting, not busy
  (busy?), their harness not paused, their tools not waiting out a retry,
  and not stopped by the runaway guard. A public role whose own text holds
  private is never woken (unwakeable-public-role?)."
  [state config now]
  (vec (for [id (active-role-ids state)
             :when (and (seq (waiting-memos state config id now))
                        (not (busy? state id))
                        (not (paused-until state (harness-of state config id) now))
                        (not (waiting-on-tools? state id now))
                        (not (running-away? state id config now))
                        (not (unwakeable-public-role? state config id)))]
         id)))

;; knowledge
;;
;; A fact has two kinds of time. Its validity, valid-from and valid-to, says
;; when it holds in the world; either end may be open. Each version of it
;; also has the time it was recorded, the `at` of the event that wrote it.
;; A change in the world supersedes a fact: the old one gets a new version
;; that ends where the change begins, and the new state of affairs is a new
;; fact. A correction says the record was wrong: it writes a new version of
;; the same fact, so asking what was known before the correction still
;; gives the old answer. No version is ever dropped.

(defn fact [state id] (get-in state [:facts id]))

(defn- not-after? [^Instant a ^Instant b] (not (after? a b)))

(defn fact-as-known
  "The fact as it was recorded at `known-at`, or nil if it had not been
  recorded yet. With no `known-at`, as it is recorded now."
  [{:keys [versions] :as f} known-at]
  (when-let [v (if known-at
                 (last (take-while #(not-after? (:recorded-at %) known-at) versions))
                 (peek versions))]
    (merge (select-keys f [:id :supersedes]) v)))

(defn holds-at?
  "Whether a version of a fact says it holds at world time `as-of`."
  [{:keys [valid-from valid-to retracted]} as-of]
  (and (not retracted)
       (or (nil? valid-from) (not-after? valid-from as-of))
       (or (nil? valid-to) (after? valid-to as-of))))

(defn under-topic? [topic t]
  (or (nil? topic) (= topic t) (and t (str/starts-with? t (str topic "/")))))

(declare fact-shown-to-public?)

(defn facts
  "The facts holding at world time :as-of, as recorded at :known-at, by id.
  With :all, every fact recorded by then and not retracted, whatever its
  validity. :topic keeps that topic and the topics under it. :search ranks
  what is left by how well its text matches (relay.search, BM25), best
  first and ties by id, keeping only facts that share a word with it; a
  search with no words in it keeps facts whose text contains it, ignoring
  case. Every filter applies before the ranking, so the ranking says
  nothing about the facts left out. With :public-only, only facts a
  public role can see now (fact-shown-to-public? of the current version,
  as fact_history asks) whose version shown is public too, before any
  search, so a search or an earlier known_at says nothing about the
  others."
  [state {:keys [as-of known-at topic search all public-only]}]
  (let [as-of (or as-of known-at (:last-at state))
        found (->> (vals (:facts state))
                   (filter #(or (not public-only) (fact-shown-to-public? state (fact-as-known % nil))))
                   (keep #(fact-as-known % known-at))
                   (filter #(or (not public-only) (and (:public %) (not (private? (item-labels %))))))
                   (filter #(and (if all (not (:retracted %)) (holds-at? % as-of))
                                 (under-topic? topic (:topic %))))
                   (sort-by :id))]
    (vec (if (blank? search)
           found
           (or (search/rank found search {:text-fn :text :tie-fn :id})
               (let [needle (str/lower-case search)]
                 (filter #(str/includes? (str/lower-case (:text %)) needle) found)))))))

(defn facts-shown
  "The facts a reader is shown for a query (as for facts, without
  :public-only, which this sets): a public reader only public ones, any
  other every one."
  [state q {:keys [public]}]
  (facts state (assoc q :public-only (boolean public))))

;; The agent's calendar. An event is versioned like a fact: adding it writes
;; its first version, every change a new one with the labels of what the
;; writer had seen, and removing it a last one that says so. No version is
;; dropped, so the log still answers for what the calendar said before.
;; relay.ics renders the events; the feed carries only what is here, and
;; only roles write here (calendar-writer!), never the operator.

(def calendar-limit
  "How many events the feed may carry at once: live ones that have not been
  over for long, and removed ones still listed as cancelled (ics/listed?).
  A runaway session cannot fill the feed, by adding or by adding and
  removing."
  1000)

(defn calendar-event
  "An event as it stands now: its current version with :id, or nil."
  [state id]
  (when-let [e (get-in state [:calendar id])]
    (assoc (peek (:versions e)) :id id)))

(defn calendar-removed? [event] (boolean (:removed event)))

(defn calendar-events
  "The calendar's events as they stand now, by start and then id. Without
  :all, only live ones that have not ended by :as-of (default the last
  event's time); with :all, every one, removed ones included."
  [state {:keys [as-of all]}]
  (let [as-of (or as-of (:last-at state))]
    (->> (keys (:calendar state))
         (keep #(calendar-event state %))
         (filter #(or all (and (not (calendar-removed? %))
                               (or (nil? as-of) (after? (or (:end %) (:start %)) as-of)))))
         (sort-by (juxt :start :id))
         vec)))

(declare calendar-feed)

(defn calendar-listed-count
  "How many events the feed carries at `now`: what counts toward
  calendar-limit."
  [state now]
  (count (ics/listed now (calendar-feed state))))

(defn calendar-feed
  "Every event as relay.ics takes it: the current version, :sequence (how
  many changes it has had), :created and :modified (when its first and
  last versions were recorded), :removed-at, and :labels, so the feed
  breaks the links in text outside text shaped. A version keeps the
  labels of the one it changed, so the current one's say it all."
  [state]
  (vec (for [[id {:keys [versions]}] (sort-by key (:calendar state))
             :let [v (peek versions)]]
         (assoc (select-keys v [:title :start :end :start-date :end-date :location :description :labels])
                :id id :sequence (dec (count versions))
                :created (:recorded-at (first versions)) :modified (:recorded-at v)
                :removed-at (when (:removed v) (:recorded-at v))))))

(defn notes [state owner] (vec (sort-by :name (vals (get-in state [:notes owner])))))

(defn journal
  "A role's journal entries, oldest first, the last `limit` of them if given."
  [state owner limit]
  (let [entries (get-in state [:journals owner] [])]
    (if limit (vec (take-last limit entries)) entries)))


(defn journal-shown
  "The last `limit` entries of a role's journal that a reader may be shown,
  oldest first. A public reader is shown only public entries, and the
  others are not counted."
  [state owner limit public]
  (if public
    (vec (take-last limit (filter #(shown-to-public? % (item-labels %)) (journal state owner nil))))
    (journal state owner limit)))

(defn doc-version
  "A doc's version: the one written by event `version` if given, else the
  latest recorded at `known-at`, else the latest. Nil when there is none,
  and a removal is a version too."
  [state path {:keys [version known-at]}]
  (let [versions (get-in state [:docs path :versions])]
    (cond
      version (first (filter #(= version (:seq %)) versions))
      known-at (last (take-while #(not-after? (:at %) known-at) versions))
      :else (peek versions))))

(defn docs
  "The docs that exist, as recorded at `known-at` if given, by path."
  [state known-at]
  (->> (keys (:docs state))
       (keep #(doc-version state % {:known-at known-at}))
       (remove :removed)
       (sort-by :path)
       vec))

;; labels
;;
;; Every event carries the labels of the text it holds: a role's call
;; carries its session's labels, and an event that copies or quotes text
;; (a routine into a memo, a memo into a dead letter) carries the labels of
;; what it copied too. Each version of an object keeps the labels of the
;; event that wrote it, and what a reader is shown carries the labels of
;; the versions whose text it shows, never of versions it does not show.
;; Reading the text of relay content (a memo, fact, doc, note, journal
;; entry or routine's instructions) adds private as well; role titles and
;; instructions, routine names and doc paths carry their writers' labels
;; but are not private. A role id is text its creator chose, so wherever
;; one is shown, the labels of whoever chose it go with it.
;;
;; Labels are provenance: they say where a thing came from, and drive two
;; things only. A public role is shown only public items and its sessions
;; may never hold private (agentloop's forbid_labels), and the operator is
;; shown where a thing came from. Inside the house nothing is withheld,
;; quarantined or held because of a label.

(defn contaminated? [labels] (boolean (some #{contaminated-label} labels)))

(defn id-labels
  "The labels of a role id: those of whoever added the role. The operator
  and the dispatcher are not chosen by anyone."
  [state id]
  (or (:id-labels (role state id)) []))

(defn ids-labels [state ids]
  (apply union (map #(id-labels state %) (distinct (remove nil? ids)))))

(defn role-labels
  "What a role's id, title and instructions carry."
  [state id]
  (let [r (role state id)]
    (union (:id-labels r) (:title-labels r) (:instructions-labels r))))

(defn memo-labels
  "What reading a memo addressed to you adds: its writers' labels, private
  unless it is public, and the labels of its sender's id. A public memo is
  public as written, its sender's id with it (decision 6): a house role
  whose id was written in private may still write to a scout, which learns
  that id so it can answer, and nothing else of the role."
  [state m]
  (if (:public m)
    (item-labels m)
    (item-labels m (id-labels state (:from m)))))

(defn public-role?
  "Whether a role is public (relay.config/public?): a scout. Its sessions
  never hold private, so it is shown only public items and has nothing
  private to leak."
  [config role-id]
  (config/public? config role-id))

(defn public-caller?
  "Whether a role's call is to be treated as a public role's: shown only
  public items and refused anything private. It is when relay.edn makes
  the role public now, or when the wake that made the call (named in the
  tool command relay gave the harness) began public, so that changing
  relay.edn while a session runs never widens what that session sees."
  [state config actor wake-id]
  (boolean
   (and (not= operator actor) (not= dispatcher actor)
        (or (public-role? config actor)
            (let [w (get-in state [:wakes wake-id])]
              (and (= actor (:role w)) (:public-session w)))))))

(defn shown-to-public?
  "Whether a public role may be shown an item: public, and nothing it
  shows carries private (`labels`, its labels as read)."
  [item labels]
  (and (:public item) (not (private? labels))))

(defn version-labels
  "What showing one version of a fact or doc adds, with who wrote it."
  [state v]
  (union (:labels v) (id-labels state (:actor v))))

(defn path-labels
  "What showing a doc's path adds: the labels of whoever first chose it."
  [state path]
  (or (get-in state [:docs path :path-labels]) []))

(defn doc-shown-to-public?
  "Whether a public role may be shown a version of a doc: the version is
  public, and neither it, its writer's id nor the doc's path carries
  private."
  [state path v]
  (boolean (and v (get-in state [:docs path :path-public])
                (shown-to-public? v (union (item-labels v) (version-labels state v) (path-labels state path))))))

(defn fact-shown-to-public?
  "Whether a public role may be shown a version of a fact."
  [state v]
  (boolean (and v (shown-to-public? v (union (item-labels v) (version-labels state v))))))

(defn notes-labels
  "What showing these notes adds."
  [notes]
  (apply union (map item-labels notes)))

(defn journal-labels [entries]
  (apply union (map item-labels entries)))

(defn routine-labels [state owner name] (or (:labels (routine state owner name)) []))

(defn tool-labels
  "The static labels relay.edn gives an external tool: what any call to it
  adds to the session."
  [config tool-name]
  (or (get-in config [:tools tool-name :labels]) []))

(defn session-labels-bound
  "Every label a role's session could hold by now: anything relay keeps
  could have been read, and any tool it is granted called. Text a session
  wrote that relay was not told the labels of (what a wake said when the
  harness gave no labels) carries this."
  [state config role-id]
  (content-labels (:seen-labels state)
                  (mapcat #(tool-labels config %) (config/role-tools config role-id))))

(defn prompt-notes
  "A role's notes as its system prompt shows them: all of them, or for a
  public role only its public ones."
  [state config owner]
  (if (public-role? config owner)
    (filterv #(shown-to-public? % (item-labels %)) (notes state owner))
    (notes state owner)))

(def wake-journal-entries
  "How many of its latest journal entries a wake's prompt shows a role."
  3)

(defn prompt-journal
  "The tail of a role's journal as a wake's prompt shows it: the entries
  the journal tool would show for the last wake-journal-entries, oldest
  first."
  [state config owner]
  (journal-shown state owner wake-journal-entries (public-role? config owner)))

(defn prompt-skills
  "A role's skills as its system prompt lists them: [{:path :title
  :use-when :labels}]. The skills are the docs under skills/<role>/ whose
  latest version exists; a public role is shown only its public ones."
  [state config role]
  (let [prefix (str "skills/" role "/")
        public (public-role? config role)]
    (vec (for [path (sort (filter #(str/starts-with? % prefix) (keys (:docs state))))
               :let [v (doc-version state path {})]
               :when (and v (not (:removed v)) (or (not public) (doc-shown-to-public? state path v)))]
           (assoc (skills/parse (:content v)) :path path
                  :labels (union (item-labels v (version-labels state v)) (path-labels state path)))))))

(defn prompt-fact-topics
  "The fact topics a wake's prompt lists for a role: {:topics [{:topic
  :count :labels}], sorted}, counting the facts that hold now under
  exactly each topic (nil for facts with none). The facts are the ones the
  facts tool shows with no arguments: only public ones to a public role."
  [state config role]
  {:topics (->> (group-by :topic (facts-shown state {} {:public (public-role? config role)}))
                (map (fn [[topic group]] {:topic topic :count (count group)
                                          :labels (apply union (map item-labels group))}))
                (sort-by #(or (:topic %) "~"))
                vec)})

(defn card [state id] (get-in state [:cards id]))

(defn card-labels
  "What reading a card adds: private, and the labels of the text it shows
  now (relay.cards/text-labels). Ticks and cell states add none."
  [c]
  (content-labels (cards/text-labels c)))

(defn pending-presses
  "The presses of a card's buttons that their owner has not yet finished,
  oldest first, as {:card :component :to :since :state}: :sent while the
  memo waits for the owner, :working once a running wake of the owner has
  taken it up (it is among that wake's memos). A press is over when its
  memo is closed or dead. This is relay's answer, sent to every client
  with the arrangement (relay#268): none works it out from what it sent."
  [state]
  (let [taken (into #{} (comp (filter #(= :running (:status %))) (mapcat :memos)) (vals (:wakes state)))]
    (vec (for [m (sort-by :id (vals (:memos state)))
               :when (and (:press m) (= :unread (:status m)))]
           {:card (get-in m [:press :card]) :component (get-in m [:press :component])
            :to (:to m) :since (:sent-at m)
            :state (if (taken (:id m)) :working :sent)}))))

(defn press-states
  "What a client is told of the presses of a card's buttons (relay#268,
  P2d): `pending-presses`, and for each button whose latest press its owner
  has closed, that press with :state :done, until the button is pressed
  again. So a client can say the owner took a press up and finished it,
  rather than the press merely vanishing. A press whose memo died is not
  done and is not listed. Sorted by when it was sent."
  [state]
  (let [pending (pending-presses state)
        waiting (into #{} (map (juxt :card :component)) pending)
        in-wake (into #{} (comp (filter #(= :running (:status %))) (mapcat :memos)) (vals (:wakes state)))
        latest (->> (vals (:memos state))
                    (filter :press)
                    (group-by (juxt (comp :card :press) (comp :component :press)))
                    (map (fn [[_ ms]] (apply max-key :id ms))))
        ;; A closed memo still held by a running wake is not done: the owner
        ;; may keep working after memo_close, so it stays :working until the
        ;; wake ends.
        closed (for [m latest
                     :when (and (= :read (:status m))
                                (not (waiting [(get-in m [:press :card]) (get-in m [:press :component])])))]
                 {:card (get-in m [:press :card]) :component (get-in m [:press :component])
                  :to (:to m) :since (:sent-at m)
                  :state (if (in-wake (:id m)) :working :done)})]
    (vec (sort-by (juxt :since :card :component) (concat pending closed)))))

(defn- arranged
  "The arrangement as arrangement says it, with `main-role` as the board's
  owner."
  [state main-role]
  (let [presses (press-states state)]
    (mapv (fn [pg]
            ;; Who keeps a page: the role that owns its card, when that role
            ;; is still there to be told. A client sends what the operator
            ;; types under a page to this role and works nothing out itself.
            ;; The board's is the main role, when it is active (relay#258).
            (let [owner (if (= "board" (:kind pg))
                          (when (and main-role (active-role? state main-role)) main-role)
                          (some->> (:cards pg) first (get (:cards state)) :owner))
                  here (set (:cards pg))
                  mine (filterv #(here (:card %)) presses)]
              (cond-> pg
                (and owner (not= owner operator) (active-role? state owner))
                (assoc :owner owner)
                ;; The presses waiting on this page's cards.
                (seq mine) (assoc :presses mine))))
          (places/arrangement (:places state) (:cards state)))))

(defn arrangement
  "The pages the app is arranged in, as relay.places/arrangement says: the
  board first, then the pages that hold a live surface. `main-role` is the
  id of the main role (relay.config/main-role), a string: the board's
  owner, when that role is active (relay#258). The log does not name it,
  so each caller passes it, and a caller with none is refused rather than
  sending a board nobody owns (relay#274). A caller that reads only the
  pages calls `pages`."
  [state main-role]
  (when-not (string? main-role)
    (throw (ex-info "The arrangement needs the main role, the board's owner. Call pages to read only the pages."
                    {:main-role main-role})))
  (arranged state main-role))

(defn pages
  "The arrangement's pages without the board, so with no owner to say:
  what a caller that only reads the pages uses (relay#274)."
  [state]
  (rest (arranged state nil)))

(defn board
  "The cards on the board, oldest first: the active ones, and with
  `archived` the archived ones too."
  [state archived]
  (->> (vals (:cards state))
       (filter #(or archived (cards/active? %)))
       (sort-by :id)
       vec))

;; --- recall
;;
;; Recall ranks what relay already keeps against some words, with the
;; BM25 of relay.search: the closed memos with their outcomes, journal
;; entries, docs and facts. No store of its own, no graph, no embeddings.
;; Every hit is one item of what relay keeps, carrying that item's labels
;; (so reading it adds what reading the item adds) and its sources.

(def recall-stopwords
  "Words too common to say what a text is about. They are dropped from a
  recall query, so a memo that shares only \"the\" with an entry matches
  nothing."
  #{"a" "an" "and" "are" "as" "at" "be" "been" "but" "by" "can" "could" "did" "do" "does" "for" "from"
    "had" "has" "have" "how" "if" "in" "into" "is" "it" "its" "me" "my" "not" "of" "on" "or" "our"
    "please" "so" "that" "the" "their" "them" "then" "there" "these" "this" "to" "was" "we" "were"
    "what" "when" "where" "which" "who" "will" "with" "would" "you" "your" "about"})

(defn recall-query
  "The words of `text` worth ranking by: the first 2000 characters, with
  the recall-stopwords left out. A blank string when none are left."
  [text]
  (->> (str/split (str/lower-case (subs (str text) 0 (min 2000 (count (str text))))) #"[^\p{L}\p{N}]+")
       (remove recall-stopwords)
       (str/join " ")))

(defn- recall-sources [state x]
  (sources-of state (or (:version x) (:seq x) (:id x)) (:labels x)))

(defn- recall-memo
  "A closed memo as recall shows it. A public role is shown only a public
  memo, never its outcome: an outcome is relay content (private), so a
  public reader's hit is the memo as written and nothing of what came of it."
  [state m public]
  (let [labels (memo-labels state m)
        out-labels (content-labels (:outcome-labels m))]
    (if public
      (when (shown-to-public? m labels)
        {:kind :memo :id (:id m) :ref-id (str (:id m)) :seq (:id m) :title (:subject m) :text (:body m)
         :at (:closed-at m) :labels labels :sources (recall-sources state m)})
      {:kind :memo :id (:id m) :ref-id (str (:id m)) :seq (:id m) :title (:subject m) :text (:body m)
       :outcome (:outcome m) :at (:closed-at m) :labels (union labels out-labels)
       :sources (provenance/sources (concat (recall-sources state m) (:outcome-sources m)
                                            (:outcome-labels m)))})))

(defn recall-items
  "What recall ranks for `role`: closed memos with their outcomes, journal
  entries, docs and facts, each {:kind :id :ref-id :seq :title :text :at
  :labels :sources}, a memo with its :outcome and a journal entry with
  its :owner. A role reads the memos it sent or was sent and its own
  journal; the main role (the steward) every memo and every role's
  journal. `public` limits it to what a public role may be shown: public
  items, and a memo without its outcome, so nothing private is shown,
  counted or ranked."
  [state config role public]
  (let [steward (= role (config/main-role config))
        memos (for [m (sort-by :id (vals (:memos state)))
                    :when (and (= :read (:status m)) (some? (:outcome m))
                               (or steward (= role (:to m)) (= role (:from m))))
                    :let [h (recall-memo state m public)]
                    :when h]
                h)
        journal (for [[owner entries] (sort-by key (:journals state))
                      :when (or steward (= role owner))
                      e entries
                      :let [labels (item-labels e)]
                      :when (or (not public) (shown-to-public? e labels))
                      ;; The owner's id is shown too, with what its writer carried.
                      :let [labels (union labels (id-labels state owner))]]
                  {:kind :journal :id (:id e) :ref-id (str (:id e)) :seq (:id e) :owner owner
                   :title (str "Journal of " owner) :text (:text e) :at (:at e)
                   :labels labels :sources (recall-sources state e)})
        docs (for [v (docs state nil)
                   :let [labels (union (item-labels v (version-labels state v)) (path-labels state (:path v)))]
                   :when (or (not public) (doc-shown-to-public? state (:path v) v))]
               {:kind :doc :id (:path v) :ref-id (:path v) :seq (:seq v) :title (:path v) :text (:content v)
                :at (:at v) :labels labels :sources (recall-sources state v)})
        facts (for [f (facts-shown state {} {:public public})]
                {:kind :fact :id (:id f) :ref-id (str (:id f)) :seq (or (:seq f) (:id f))
                 :title (str "Fact " (:id f) (when (:topic f) (str " [" (:topic f) "]")))
                 :text (:text f) :at (:recorded-at f)
                 :labels (item-labels f (version-labels state f)) :sources (recall-sources state f)})]
    (vec (concat memos journal docs facts))))

(defn recall
  "The items recall ranks for `role` that share words with `query`, best
  first, at most `limit` (10 by default), each as recall-items shows it.
  Equal scores go to the newer item. Empty when the query has no words
  left after the recall-stopwords."
  [state config role query {:keys [limit public]}]
  (let [q (recall-query query)
        items (recall-items state config role public)
        text #(str (:title %) "\n" (:text %) (when (:outcome %) (str "\n" (:outcome %))))
        ranked (when-not (blank? q)
                 (search/rank items q {:text-fn text :tie-fn #(- (long (or (:seq %) 0)))}))]
    (vec (take (or limit 10) ranked))))

(def wake-recall-hits
  "How many hits recall puts in a wake's prompt."
  3)

(defn prompt-recall
  "The hits a wake's prompt shows a role: recall for the subjects and
  bodies of the memos it was woken for, at most wake-recall-hits. Nothing
  for a conversation, and for a public role only public items."
  [state config {:keys [role memos chat]}]
  (when-not chat
    (let [ms (keep #(memo state %) memos)
          query (str/join "\n" (mapcat (juxt :subject :body) ms))]
      (recall state config role query {:limit wake-recall-hits :public (public-role? config role)}))))

(defn prompt-cards
  "The cards a wake's or a conversation's prompt lists for a role:
  {:cards [{:id :title :kind :progress :page :labels}]}, oldest first: the
  active cards. A card on a page has that page's title as :page, the name
  the operator reads in their sidebar (relay#214), and the page title's
  labels are among the card's. Counts are numbers and add no labels. Nil
  for a public role, which has no board."
  [state config role]
  (when-not (public-role? config role)
    (let [by-card (into {} (for [pg (pages state) id (:cards pg)] [id pg]))]
      {:cards (mapv (fn [c]
                      (let [pg (get by-card (:id c))]
                        (cond-> {:id (:id c) :title (get-in c [:title :text]) :kind (:kind c)
                                 :progress (cards/progress c)
                                 :labels (content-labels (concat (get-in c [:title :labels])
                                                                 (get-in pg [:title :labels])))}
                          pg (assoc :page (get-in pg [:title :text])))))
                    (board state false))})))

(defn carried-memo-labels
  "What a memo carried in a wake adds wherever its text is shown again:
  memo-labels, and for a run of a routine that is not public, the
  routine's labels, since its subject is the routine's name. A public memo
  shows only its own text, which its labels already cover."
  [state m]
  (union (memo-labels state m)
         (when (and (:routine m) (not (:public m))) (routine-labels state (:to m) (:routine m)))))

(defn wake-labels
  "The labels of everything a wake's prompts are made of: the role's id,
  title and instructions, the notes and skills shown, the memos it
  carries and the ids of their senders, the routines they are runs of,
  the note from whoever woke it unless it was public, and the journal
  tail, fact topics, recall hits and cards a wake's prompt lists. A conversation has no
  prompt, only the instructions, notes, skills and cards."
  [state config {:keys [role memos note note-public chat]}]
  (let [ms (keep #(memo state %) memos)]
    (union (role-labels state role)
           (notes-labels (prompt-notes state config role))
           (mapcat :labels (prompt-skills state config role))
           (mapcat #(carried-memo-labels state %) ms)
           (when (and (not chat) (not (blank? note)) (not note-public)) [private-label])
           (when-not chat (journal-labels (prompt-journal state config role)))
           (when-not chat (mapcat :labels (:topics (prompt-fact-topics state config role))))
           (mapcat :labels (prompt-recall state config {:role role :memos memos :chat chat}))
           (mapcat :labels (:cards (prompt-cards state config role))))))

(defn role-id-public?
  "Whether a role's id may be shown to a public role: the operator wrote
  it with --public, or vouched for it so by rewriting the role's title and
  instructions with --public. Role text is not content and carries no
  private floor, and any role's session may have taken in the operator's
  own unlabelled AGENTS.md, so only what the operator marked public is."
  [state id]
  (let [r (role state id)]
    (boolean (and r (contains? (:public-text r) :id) (not (private? (:id-labels r)))))))

(defn role-text-public?
  "Whether a role's id, title and instructions may be shown to a public
  role: all three are public (role-id-public?), and none carries private."
  [state id]
  (let [r (role state id)]
    (boolean (and r (= #{:id :title :instructions} (:public-text r)) (not (private? (role-labels state id)))))))

(defn unwakeable-reason
  "Why a public role cannot run as one, saying what fixes it, or nil when it
  can. Its own id, title and instructions are in every prompt, so all must
  be public; and a :script harness is any program, which could claim any
  labels with no agentloop to refuse private for it."
  [state config role-id]
  (when (public-role? config role-id)
    (let [r (role state role-id)]
      (cond
        (= :script (get-in config [:harnesses (keyword (harness-of state config role-id)) :kind]))
        (str role-id " runs on a :script harness. Give it an agentloop harness with relay update "
             role-id " --harness <name>.")
        (private? (:id-labels r))
        (str "the id " role-id " was chosen by a session holding private data, so it can never be"
             " public. Add the role again under a new id with relay add <id> --public, and remove this one.")
        (not (role-text-public? state role-id))
        (str "its id, title and instructions were not all written with --public. Run relay update "
             role-id " --public --title <title> --instructions, with its instructions on stdin.")))))

(defn unwakeable-public-role?
  "A public role that cannot be run as one (unwakeable-reason). It is not
  woken until that is put right, and the tick tells the operator once."
  [state config role-id]
  (some? (unwakeable-reason state config role-id)))

;; --- evolve

(defmulti evolve* (fn [_state event] (:type event)))

(def removed-event-kinds
  "Events older versions of relay wrote for machinery that no longer
  exists: research reports and their verification, the ledger and trust
  levels; held calls and the operator's decisions on them, a
  conversation's permission requests, trusting contaminated text,
  releasing a quarantined memo, declassifying one, and the marker where
  labels began. The log is append-only, so they stay in old logs; they
  fold to nothing (I8), with two exceptions that keep old items as they
  were: the labels marker still says where labels began
  (with-legacy-labels), and a declassified memo keeps the text the
  operator vetted. Their labels still count as seen."
  #{"report/submitted" "report/verify-started" "report/verify-failed" "report/verified"
    "finding/reviewed" "ledger/entry-added" "ledger/entry-withdrawn" "ledger/status-set"
    "role/trust-level"
    "hold/opened" "hold/previewed" "hold/resolved" "hold/requeued" "hold/session-ended"
    "permission/asked" "permission/answered"
    "label/trusted" "memo/released" "memo/declassified" "labels/enabled"})

(defmethod evolve* :default [state event]
  (when-not (removed-event-kinds (:type event))
    (throw (ex-info (str "This version of relay does not know event type " (:type event)
                       " (event " (:seq event) "). Upgrade relay before reading this log.")
                  {:event event})))
  state)

(def public-item-events
  "The events that write an item a public role may be shown: these carry
  :public when their writer was public (decide sets it, never a role's
  input), and the item keeps it."
  #{"memo/sent" "routine/written" "fact/added" "fact/superseded" "fact/corrected"
    "note/written" "journal/written" "doc/put" "doc/removed" "role/added" "role/updated"})

;; changes to how a role works
;;
;; A role improves itself without asking (decision 14): its skills (docs
;; under skills/<role>/), its routines, the notes it keeps, and, for a
;; role that may add roles, other roles. Each such change is recorded
;; with what it replaced, as relay folds it, so the daily note can say
;; what changed and the operator can put back what was there.

(defn- skill-name [path]
  (let [[_ _ rest*] (str/split (str path) #"/" 3)]
    (str/replace (str rest*) #"\.md$" "")))

(defn- role-snapshot [r]
  (when r
    (assoc (select-keys r [:title :instructions :reports-to :harness :model])
           :labels (union (:title-labels r) (:instructions-labels r))
           :public (every? #(contains? (:public-text r) %) [:title :instructions]))))

(defn recipe-change
  "The change to how a role works that `event` made, folded from
  `before` (the state before it) to `after`, or nil: {:what skill |
  routine | note | role, :change added | changed | removed, :owner
  :name, :before what it replaced (nil when it was new), :delta lines
  added and removed, :peek one line of what it now says}. :seq, :at,
  :actor, :labels and :sources are the event's: the sources, what the
  session read directly, decide whether the daily note flags it."
  [before after {:keys [seq at actor labels type data] :as event}]
  (let [base {:seq seq :at at :actor actor :labels (union labels) :sources (event-sources event)}
        ch (fn [m] (merge base m))]
    (case type
      ("doc/put" "doc/removed")
      (when-let [owner (skills/owner (:path data))]
        (let [prev (doc-version before (:path data) {})
              prev (when-not (:removed prev) prev)]
          (when (or prev (= "doc/put" type))
            (ch {:what "skill" :owner owner :name (skill-name (:path data)) :path (:path data)
                 :change (cond (= "doc/removed" type) "removed" prev "changed" :else "added")
                 :before (when prev {:version (:seq prev)})
                 :delta (digest/line-delta (:content prev) (:content data))
                 :peek (when (= "doc/put" type) (digest/peek (:content prev) (:content data)))}))))

      ("routine/written" "routine/removed")
      (let [{:keys [owner name]} data
            prev (routine before owner name)
            prev (when (= :active (:status prev)) prev)
            now (routine after owner name)]
        (when (or prev (= "routine/written" type))
          (ch {:what "routine" :owner owner :name name
               :change (cond (= "routine/removed" type) "removed" prev "changed" :else "added")
               :before (when prev (select-keys prev [:schedule :instructions :labels :public]))
               :delta (digest/line-delta (:instructions prev) (:instructions data))
               :peek (when (= "routine/written" type) (digest/peek (:instructions prev) (:instructions data)))
               :schedule (when (and (= "routine/written" type) (not= (:schedule prev) (:schedule now)))
                           (:schedule now))})))

      ("note/written" "note/removed")
      (let [{:keys [owner name]} data
            prev (get-in before [:notes owner name])]
        (when (or prev (= "note/written" type))
          (ch {:what "note" :owner owner :name name
               :change (cond (= "note/removed" type) "removed" prev "changed" :else "added")
               :before (when prev (select-keys prev [:text :labels :public]))
               :delta (digest/line-delta (:text prev) (:text data))
               :peek (when (= "note/written" type) (digest/peek (:text prev) (:text data)))})))

      "reminders/changed"
      (let [{:keys [source op] rb :before after :after} data]
        (ch {:what "reminder" :owner source :name (:id after) :title (:title after) :list (:list after)
             :change (eventkit/change-name op)
             :before rb :after after
             :peek (digest/peek (str (:title rb) "\n" (:notes rb)) (str (:title after) "\n" (:notes after)))}))

      ("role/added" "role/updated" "role/removed")
      (let [id (:id data)
            prev (role before id)]
        (when (or (= "role/added" type) prev)
          (ch {:what "role" :owner id :name id
               :change (case type "role/added" "added" "role/updated" "changed" "role/removed" "removed")
               :before (when (= "role/updated" type) (role-snapshot prev))
               :delta (when-not (= "role/removed" type)
                        (digest/line-delta (when (= "role/updated" type) (:instructions prev))
                                           (:instructions (role after id))))
               :peek (when-not (= "role/removed" type)
                       (digest/peek (when (= "role/updated" type) (:instructions prev))
                                    (:instructions (role after id))))})))
      nil)))

(defn- shown-change
  "A recorded change as anything shows it. The record is not the authority
  on a reminder's words: it holds the labels of the session that made the
  change, which may have read nothing from outside while the title it
  finished was an injected one. So a change to a reminder takes the labels
  and sources of the outside texts its reminder carries from the set
  (relay.eventkit/shown-provenance), on top of its own."
  [state c]
  (if (= "reminder" (:what c))
    (let [{:keys [labels sources]} (eventkit/shown-provenance (:reminder-outside state) (remove nil? [(:before c) (:after c)]))]
      (cond-> (assoc c :labels (union (:labels c) labels))
        ;; What the operator did is hers whatever it touched, so her undo
        ;; is not shaped by anything: only a role's change takes the sources.
        (not (#{operator dispatcher} (:actor c)))
        (assoc :sources (vec (sort (distinct (concat (event-sources c) sources)))))))
    c))

(defn recipe-changes
  "Every recorded change to how a role works, oldest first, as a display
  shows it (shown-change). Every path that shows a change reads it here."
  [state]
  (mapv #(shown-change state %) (:recipe-changes state)))

(defn recipe-change-by-seq
  "The recorded change the event `seq` made, or nil."
  [state seq]
  (first (filter #(= seq (:seq %)) (recipe-changes state))))

(defn- recipe-key
  "The thing a change is to: a skill by its path, anything else by what
  it is, its owner and its name."
  [{:keys [what path owner name]}]
  (pr-str (if (= "skill" what) [what path] [what owner name])))

(defn- note-recipe-change
  "Records the change `event` made, if any, with :prior, the seq of the
  change before it to the same thing (nil for the first), so an undo can
  tell which change made the version it puts back."
  [after before event]
  (if-let [c (recipe-change before after event)]
    (let [k (recipe-key c)
          c (assoc c :prior (get-in before [:recipe-last k]))]
      (-> after
          (update :recipe-changes (fnil conj []) c)
          (assoc-in [:recipe-last k] (:seq c))))
    after))

(defn evolve [state {:keys [seq at] :as event}]
  (when-not (= seq (:next-seq state))
    (throw (ex-info (str "Event " seq " is out of order; expected " (:next-seq state) ".")
                    {:event event})))
  (let [{:keys [labels]} event]
    ;; A public item never carries private: decide refuses what would make
    ;; one, so this can only be a bug, and nothing is folded past it.
    (when (and (:public event) (not (removed-event-kinds (:type event)))
               (or (private? labels) (not (public-item-events (:type event)))))
      (throw (ex-info (str "Event " seq " is public and carries private, or is not an item a public role"
                           " may read. relay refuses to read it.")
                      {:event event})))
    (-> (evolve* state event)
        (cond-> (sequential? (:sources event)) (assoc-in [:sources seq] (vec (:sources event))))
        (note-recipe-change state event)
        (update :seen-labels union labels)
        (update :first-at #(or % (inst at)))
        (assoc :next-seq (inc seq) :last-at (inst at)))))

(def legacy-labels
  "What anything a role or the dispatcher wrote before relay kept labels
  is taken to have seen: no record says otherwise, so everything."
  [contaminated-label private-label])

(defn with-legacy-labels
  "The events as replay folds them. Every event before the log's first
  labels/enabled marker, by anyone but the operator, carries
  legacy-labels and is not public: relay did not record what its writer
  had seen. The operator's own writing is hers. The marker itself is a
  removed kind and folds to nothing; only its place in the log counts. A
  log with no marker was written by a relay that kept labels from the
  start (this one never writes the marker)."
  [events]
  (if-let [marker (some #(when (= "labels/enabled" (:type %)) (:seq %)) events)]
    (map (fn [{:keys [seq actor] :as event}]
           (if (and (< seq marker) (not= operator actor))
             (-> event (update :labels union legacy-labels) (dissoc :public))
             event))
         events)
    events))

(defn replay
  "The state the events fold to (with-legacy-labels)."
  [events]
  (reduce evolve empty-state (with-legacy-labels events)))

(defmethod evolve* "role/added" [state {:keys [seq at data labels public]}]
  (let [{:keys [id title instructions reports-to harness model]} data]
    (assoc-in state [:roles id] {:id id :title title :instructions instructions :reports-to reports-to
                                 :harness harness :model model :status :active
                                 :added-at (inst at) :version seq
                                 ;; Each piece of text carries the labels of
                                 ;; whoever wrote what it says now.
                                 :id-labels (union labels) :title-labels (union labels)
                                 :instructions-labels (union labels)
                                 ;; Which of its texts the operator wrote
                                 ;; with --public.
                                 :public-text (if public #{:id :title :instructions} #{})})))

(defmethod evolve* "role/updated" [state {:keys [seq data labels public]}]
  (let [mark (fn [r k] (update r :public-text (fnil (if public conj disj) #{}) k))]
    (update-in state [:roles (:id data)]
               #(cond-> (merge % (select-keys data [:title :instructions :reports-to :harness :model]))
                  (or (contains? data :title) (contains? data :instructions)) (assoc :version seq)
                  (contains? data :title) (-> (assoc :title-labels (union labels)) (mark :title))
                  (contains? data :instructions) (-> (assoc :instructions-labels (union labels)) (mark :instructions))
                  ;; Rewriting both with --public, the operator has the id in
                  ;; front of them too, and vouches for it.
                  (and public (contains? data :title) (contains? data :instructions)) (mark :id)))))

(defmethod evolve* "role/removed" [state {:keys [at data]}]
  (update-in state [:roles (:id data)] assoc :status :removed :removed-at (inst at)))

(defn- with-live-links
  "The state with each of `links` live, except one the operator dropped."
  [state links]
  (let [dropped (get-in state [:links :dropped])]
    (update-in state [:links :live] into (remove dropped (filter text/link? links)))))

(defmethod evolve* "memo/sent" [state {:keys [seq at data labels public]}]
  (let [{:keys [from to subject body routine about links press]} data]
    (-> state
        (assoc-in [:memos seq] {:id seq :from from :to to :subject subject :body body
                                :routine routine :about about :press press :sent-at (inst at) :status :unread
                                :attempts 0 :retry-at nil :labels (union labels)
                                :public (true? public)})
        ;; A scout's memo names the links in it that the web showed it.
        (with-live-links links))))

(defmethod evolve* "link/kept" [state {:keys [data]}]
  (-> state
      (update-in [:links :dropped] disj (:link data))
      (update-in [:links :live] conj (:link data))))

(defmethod evolve* "link/dropped" [state {:keys [data]}]
  (-> state
      (update-in [:links :live] disj (:link data))
      (update-in [:links :dropped] conj (:link data))))

(defmethod evolve* "memo/closed" [state {:keys [at actor data labels sources]}]
  (update-in state [:memos (:memo data)]
             #(cond-> (assoc % :status :read :outcome (:outcome data) :closed-at (inst at) :closed-by actor
                             :retry-at nil :outcome-labels (union labels))
                ;; The operator's request closed in a wake: what came of it
                ;; is told when the wake (or the conversation's turn) ends.
                (:reply-held data) (assoc :reply-held (:reply-held data) :outcome-sources sources))))

(defmethod evolve* "memo/declassified" [state {:keys [data]}]
  ;; Declassify is gone, and so is what it did to who may read the memo:
  ;; it stays as private as it was written. Its text stays the one the
  ;; operator vetted, as it always read after this event.
  (if (get-in state [:memos (:memo data)])
    (update-in state [:memos (:memo data)]
               #(cond-> %
                  (string? (:subject data)) (assoc :subject (:subject data))
                  (string? (:body data)) (assoc :body (:body data))))
    state))

(defmethod evolve* "memo/attempt-failed" [state {:keys [data]}]
  (update-in state [:memos (:memo data)] assoc
             :attempts (:attempt data) :retry-at (inst (:retry-at data))))

(defmethod evolve* "memo/dead-lettered" [state {:keys [seq at data labels]}]
  (let [{:keys [memo reason explanation attempts transcript-tail wake]} data]
    (-> state
        (update-in [:memos memo] assoc :status :dead :attempts attempts :retry-at nil)
        (assoc-in [:dead-letters seq] {:id seq :memo memo :reason reason
                                       :explanation explanation :attempts attempts
                                       :transcript-tail transcript-tail :wake wake
                                       :created-at (inst at) :status :open
                                       :labels (union labels)}))))

(defmethod evolve* "memo/requeued" [state {:keys [data]}]
  (let [id (:memo data)]
    (-> state
        (update-in [:memos id] assoc :status :unread :attempts 0 :retry-at nil)
        (update :dead-letters
                (fn [letters]
                  (into {} (map (fn [[k l]]
                                  [k (if (and (= id (:memo l)) (= :open (:status l)))
                                       (assoc l :status :requeued)
                                       l)]))
                        letters))))))

(defmethod evolve* "memo/superseded" [state {:keys [data]}]
  (let [id (:memo data)]
    (-> state
        (assoc-in [:memos id :superseded-by] (:by data))
        (update :dead-letters
                (fn [letters]
                  (into {} (map (fn [[k l]]
                                  [k (if (and (= id (:memo l)) (= :open (:status l)))
                                       (assoc l :status :superseded)
                                       l)]))
                        letters))))))

(defmethod evolve* "routine/written" [state {:keys [seq at data labels public]}]
  (let [{:keys [owner name schedule instructions]} data]
    (update-in state [:routines owner name]
               (fn [r] (assoc r :owner owner :name name :schedule schedule
                              :instructions instructions :baseline (inst at)
                              :status :active :labels (union labels) :version seq
                              :public (true? public))))))

(defmethod evolve* "routine/removed" [state {:keys [data]}]
  (assoc-in state [:routines (:owner data) (:name data) :status] :removed))

(defmethod evolve* "routine/fired" [state {:keys [at data]}]
  (let [{:keys [owner name memo one-off]} data]
    (update-in state [:routines owner name] assoc
               :baseline (inst at) :last-memo memo
               :status (if one-off :retired :active))))

(defn definition-changed?
  "Whether a wake's tools-error says an MCP tool's definition changed
  under its session: agentloop gives the digest the session pinned and the
  one the server lists now. Such a session cannot go on."
  [tools-error]
  (boolean (and (map? tools-error) (:pinned tools-error) (:got tools-error))))

(defmethod evolve* "wake/started" [state {:keys [seq at data]}]
  (let [{:keys [role memos note note-public public-session resumes harness pid pid-start chat]} data]
    (cond-> (assoc-in state [:wakes seq] {:id seq :role role :memos (vec memos) :note note
                                          :note-public (true? note-public)
                                          :public-session (true? public-session)
                                          :resumes resumes :harness harness :pid pid
                                          :pid-start pid-start :started-at (inst at)
                                          :status :running :chat (boolean chat)})
      ;; A conversation's turns: none yet, none ended and none seen.
      chat (update-in [:wakes seq] assoc :turn :idle :turns 0 :turns-ended 0 :seen 0
                      :last-activity (inst at))
      ;; A conversation leaves an interrupted wake to be resumed later.
      (not chat) (assoc-in [:roles role :interrupted-wake] nil))))

(defmethod evolve* "wake/ended" [state {:keys [at data labels]}]
  (let [{:keys [wake outcome exit crashed cut-short session sessions said transcript usage cost-usd tools-error]} data
        role-id (get-in state [:wakes wake :role])
        chat (get-in state [:wakes wake :chat])]
    (cond-> (update-in state [:wakes wake] assoc
                       :status :ended :ended-at (inst at) :outcome outcome :exit exit
                       :crashed (boolean crashed) :cut-short (boolean cut-short)
                       :session session :said said :transcript transcript :labels (union labels))
      sessions (assoc-in [:wakes wake :sessions] (vec sessions))
      ;; What its model calls used and cost. A wake from before relay kept
      ;; them, or whose cost is unknown, has none: never 0.
      (map? usage) (assoc-in [:wakes wake :usage] usage)
      (number? cost-usd) (assoc-in [:wakes wake :cost-usd] cost-usd)
      ;; A wake the harness failed, or one cut short at its deadline, is
      ;; kept to be resumed. A conversation is not, and nor is a session
      ;; whose tool changed under it: the next wake starts afresh.
      (and (or (not= "ran" outcome) cut-short) (not chat) (not (definition-changed? tools-error)))
      (assoc-in [:roles role-id :interrupted-wake] wake)
      ;; A wake that ran had its tools; a conversation clears no block.
      (and (= "ran" outcome) (not chat) (get-in state [:roles role-id :tools-unavailable]))
      (update-in [:roles role-id] dissoc :tools-unavailable)
      ;; It also ends a streak of changed definitions (tools-unavailable).
      (and (= "ran" outcome) (not chat) (get-in state [:roles role-id :tool-changed]))
      (update-in [:roles role-id] dissoc :tool-changed))))

(defmethod evolve* "tool/pinned" [state {:keys [data]}]
  (cond-> (assoc-in state [:tool-pins (:tool data)] (:digest data))
    ;; Taken because the definition changed under that role's session.
    (and (:role data) (get-in state [:roles (:role data)]))
    (assoc-in [:roles (:role data) :tool-changed] (:tool data))))

(defn tool-pin
  "The definition digest relay accepted for an MCP tool, by its name in
  relay.edn, or nil before its first use."
  [state tool]
  (get-in state [:tool-pins tool]))

(defmethod evolve* "role/tools-unavailable" [state {:keys [at data]}]
  (let [{:keys [role wake session server tool retry-at tries]} data]
    (assoc-in state [:roles role :tools-unavailable]
              {:wake wake :session session :server server :tool tool :since (inst at)
               :retry-at (inst retry-at) :tries tries})))

(defmethod evolve* "conversation/line-dropped" [state _] state)

(defmethod evolve* "conversation/turn-started" [state {:keys [at data]}]
  (let [{:keys [wake session turn]} data]
    (update-in state [:wakes wake] assoc :turn :running :turns turn :turn-session session
               :last-activity (inst at))))

(defmethod evolve* "conversation/turn-ended" [state {:keys [at data]}]
  (let [{:keys [wake turn stop-reason]} data]
    (update-in state [:wakes wake] assoc :turn :idle :turns-ended turn :stop-reason stop-reason
               :last-activity (inst at))))

(defmethod evolve* "conversation/seen" [state {:keys [data]}]
  (assoc-in state [:wakes (:wake data) :seen] (:turn data)))

(defmethod evolve* "thread/named" [state {:keys [labels data]}]
  (update-in state [:wakes (:wake data)] assoc :name (:name data) :name-labels (union labels)))

(defmethod evolve* "thread/naming-spent" [state {:keys [at data]}]
  ;; What a model call that named a conversation cost. It is no wake, so
  ;; it is kept as a row the spend counts beside the wakes (spend-rows).
  (let [{:keys [role outcome cost-usd]} data]
    (update state :naming-spend (fnil conj [])
            (cond-> {:role role :ended-at (inst at) :outcome outcome}
              (number? cost-usd) (assoc :cost-usd cost-usd)))))

(defmethod evolve* "thread/reopened" [state {:keys [at data]}]
  (assoc-in state [:wakes (:wake data) :reopened-at] (inst at)))

(defmethod evolve* "harness/paused" [state {:keys [data]}]
  (let [{:keys [harness reason until failed-tries down-since said local]} data]
    (update-in state [:harnesses harness] assoc
               :condition reason :paused-until (inst until) :failed-tries failed-tries
               :down-since (inst down-since) :said said :local (true? local))))

(defn resolve-alerts
  "Marks the alerts the operator was sent about a trouble that is over as
  resolved at event `seq`: those whose :origin is in `origins` and whose
  `k` is `v`. A resolved alert leaves what is ready for them
  (relay.ready). Pure."
  [state seq origins k v]
  (reduce (fn [st [id m]]
            (if (and (origins (:origin m)) (= v (get m k)) (not (:resolved m)))
              (update-in st [:messages id] assoc :resolved seq :rev seq)
              st))
          state (:messages state)))

(defmethod evolve* "harness/recovered" [state {:keys [seq data]}]
  (-> state
      (assoc-in [:harnesses (:harness data)] {:condition "available" :failed-tries 0})
      (resolve-alerts seq #{"harness-needs-attention" "harness-unreachable"} :harness (:harness data))))

(defn- told
  "What relay remembers it told the operator, from a message's :origin,
  so it is told once."
  [state {:keys [origin harness role week percent reason] :as about} at]
  (cond-> state
    (#{"harness-needs-attention" "harness-unreachable"} origin)
    (assoc-in [:harnesses harness :operator-told] true)
    (= "runaway-guard-tripped" origin)
    (assoc-in [:guards role] (inst at))
    (= "public-role-cannot-run" origin)
    (assoc-in [:unwakeable-told role] reason)
    (= "public-role-can-run" origin)
    (update :unwakeable-told dissoc role)
    (= "ingest-failing" origin)
    (assoc-in [:ingest (:source about) :failing :told] true)
    ;; The highest share of the weekly budget told for each week.
    (= "budget-reached" origin)
    (update-in [:budget-told week] (fnil max 0) percent)))

(defn- add-message [state {:keys [seq at labels] :as event} data]
  (let [parent (get-in state [:messages (:in-reply-to data)])]
    (-> (cond-> state
          ;; Web work that runs again ends the alert that said it stopped.
          (= "public-role-can-run" (:origin data))
          (resolve-alerts seq #{"public-role-cannot-run"} :role (:role data)))
        (assoc-in [:messages seq]
                  (-> (dissoc data :route)
                      (assoc :id seq :created-at (inst at) :rev seq :labels (union labels)
                             :sources (event-sources event)
                             :thread (or (:thread parent) seq)
                             :deliveries (messages/deliveries (:route data)))))
        (told data at))))

(defmethod evolve* "message/created" [state {:keys [data] :as event}]
  (add-message state event data))

;; What an older relay recorded: a notification, pushed then. It folds
;; into the message it would be now, with nothing left to deliver, as
;; history: done, so it is not ready for the operator, and not to be
;; answered, since what it asked about (a held call, a report) is gone.
(defmethod evolve* "notification/created" [state {n :seq :keys [data] :as event}]
  (-> (add-message state event (messages/from-notification data))
      (update-in [:messages n] assoc :legacy true :resolved n)))

(defmethod evolve* "notification/delivered" [state _] state)
(defmethod evolve* "notification/failed" [state _] state)

(defn- delivery [state {:keys [seq data]} f]
  (reduce (fn [state id]
            (if (get-in state [:messages id :deliveries (:channel data)])
              (-> state
                  (update-in [:messages id :deliveries (:channel data)] f)
                  (assoc-in [:messages id :rev] seq))
              state))
          state (:messages data)))

(defmethod evolve* "message/delivered" [state event]
  (delivery state event #(-> % (assoc :status :delivered) (dissoc :retry-at :error))))

(defmethod evolve* "message/failed" [state {:keys [data] :as event}]
  (delivery state event #(assoc % :status :failed :error (:error data) :attempts (:attempt data)
                                :retry-at (inst (:retry-at data)))))

;; A reply the operator sent to a message, verified as theirs by the
;; channel it came through (relay.ingest for mail). It joins the
;; message's thread; the memo it became is :memo.
(defmethod evolve* "message/replied" [state {:keys [seq at data]}]
  (if (get-in state [:messages (:message data)])
    (-> state
        (cond-> (:memo data) (update :reply-memos (fnil conj #{}) (:memo data)))
        (update-in [:messages (:message data) :replies] (fnil conj [])
                   {:id seq :at (inst at) :channel (:channel data) :text (:text data) :memo (:memo data)})
        (assoc-in [:messages (:message data) :rev] seq))
    state))

;; What an ingest source has brought in. :seen is [[key version] ...],
;; :gone the keys it no longer has; pairs, not a map, since the log's
;; JSON would make the keys keywords.
(defmethod evolve* "ingest/polled" [state {n :seq at :at data :data}]
  (cond-> (update-in (resolve-alerts state n #{"ingest-failing"} :source (:source data)) [:ingest (:source data)]
                     (fn [r]
                       (-> (or r {:seen {}})
                           (update :seen #(apply dissoc (into (or % {}) (map vec (:seen data))) (:gone data)))
                           (assoc :cursor (:cursor data))
                           (cond-> (contains? data :snapshot) (assoc :snapshot (vec (:snapshot data)) :snapshot-at (inst at)))
                           (dissoc :failing))))
    ;; New GitHub items from people, for the tick's one push.
    (seq (:people data)) (update :github-news (fnil into []) (:people data))))

(defmethod evolve* "github/announced" [state _]
  (assoc state :github-news []))

(defmethod evolve* "ingest/failed" [state {:keys [at data]}]
  (update-in state [:ingest (:source data)]
             (fn [r]
               (-> (or r {:seen {}})
                   (update :failing (fn [f] {:since (or (:since f) (inst at)) :error (:error data)
                                             :told (boolean (:told f))}))))))

;; What a role prepared for the operator with an edit tool that is not
;; relay's own: a draft in her account, say. relay.dispatch reads the
;; calls out of a session and records each one (:prepared/record), so
;; the client's ready view (relay.ready) can say what is waiting and
;; where.
(defmethod evolve* "prepared/recorded" [state {:keys [seq at actor data labels] :as event}]
  (-> state
      (assoc-in [:prepared seq] (assoc (select-keys data [:tool :call :title :where :preview])
                                       :id seq :at (inst at) :role actor :labels (union labels)
                                       :sources (event-sources event)))
      (assoc-in [:prepared-calls (str (:tool data) "/" (:call data))] seq)))

(defn- fact-version [{:keys [seq at actor labels public]} change {:keys [topic text valid-from valid-to]}]
  {:seq seq :recorded-at (inst at) :actor actor :change change :labels (union labels) :public (true? public)
   :topic topic :text text :valid-from (inst valid-from) :valid-to (inst valid-to)})

(defn- add-version [state id version]
  (update-in state [:facts id :versions] (fnil conj []) version))

(defmethod evolve* "fact/added" [state {:keys [seq data] :as event}]
  (-> state
      (assoc-in [:facts seq] {:id seq :supersedes nil})
      (add-version seq (fact-version event :added data))))

(defmethod evolve* "fact/superseded" [state {:keys [seq data] :as event}]
  (let [old (:fact data)
        ended (assoc (dissoc (peek (get-in state [:facts old :versions])) :why)
                     :seq seq :recorded-at (inst (:at event)) :actor (:actor event)
                     ;; It still says what the old version said.
                     :change :superseded :labels (union (:labels (peek (get-in state [:facts old :versions])))
                                                        (:labels event))
                     ;; decide marks it public only when the old version was.
                     :public (true? (:public event))
                     :valid-to (inst (:valid-from data)) :superseded-by seq)]
    (-> state
        (add-version old ended)
        (assoc-in [:facts seq] {:id seq :supersedes old})
        (add-version seq (fact-version event :added (dissoc data :fact))))))

(defmethod evolve* "fact/corrected" [state {:keys [data] :as event}]
  (let [{:keys [fact retracted why superseded-by]} data]
    (add-version state fact (cond-> (assoc (fact-version event (if retracted :retracted :corrected) data)
                                           :why why :superseded-by superseded-by)
                              retracted (assoc :retracted true)))))

(defn- calendar-version
  "One version of an event. An all-day event also has :start-date and
  :end-date, the first day and the day after the last (as iCalendar's
  DTEND is), as LocalDates; its :start and :end are the starts of those
  days in the operator's zone when it was written, which order and list
  it among the others."
  [{:keys [seq at actor labels]} change {:keys [title start end start-date end-date location description why]}]
  (cond-> {:seq seq :recorded-at (inst at) :actor actor :change change :labels (union labels)
           :title title :start (inst start) :end (inst end) :location location :description description
           :why why :removed (= change :removed)}
    start-date (assoc :start-date (LocalDate/parse (str start-date)) :end-date (LocalDate/parse (str end-date)))))

(defn- add-calendar-version [state id version]
  (update-in state [:calendar id :versions] (fnil conj []) version))

(defmethod evolve* "calendar/added" [state {:keys [seq data] :as event}]
  (add-calendar-version state seq (calendar-version event :added data)))

(defmethod evolve* "calendar/changed" [state {:keys [data] :as event}]
  (add-calendar-version state (:event data) (calendar-version event :changed data)))

(defmethod evolve* "calendar/removed" [state {:keys [data] :as event}]
  (let [old (peek (get-in state [:calendar (:event data) :versions]))]
    ;; It still says what the last version said.
    (add-calendar-version state (:event data)
                          (calendar-version event :removed
                                            (assoc (select-keys old [:title :start :end :start-date :end-date :location :description])
                                                   :why (:why data)
                                                   :start (some-> (:start old) str) :end (some-> (:end old) str))))))

;; Reminders the roles wrote (relay.reminders). The call is recorded before
;; the binary runs and its outcome after, as files_move's are, so a relay
;; stopped between leaves a call that says to check by hand. What a write
;; did updates the source's snapshot and what it has seen, so the next
;; poll does not report the role's own change back to it.
(defmethod evolve* "reminders/changing" [state {:keys [seq at actor labels data] :as event}]
  (-> state
      (assoc-in [:reminder-calls seq]
                {:id seq :actor actor :at (inst at) :labels (union labels) :sources (event-sources event)
                 :source (:source data) :op (:op data) :args (:args data)
                 :status :changing})
      (update :reminder-outside eventkit/note-outside labels (event-sources event) (:args data))))

(defmethod evolve* "reminders/changed" [state {:keys [data]}]
  (let [{:keys [call source before after]} data]
    (cond-> (update-in state [:ingest source]
                       (fn [r] (-> (or r {:seen {}})
                                   (update :snapshot #(eventkit/snapshot-with % after))
                                   (assoc-in [:seen (:id after)] (eventkit/version after)))))
      call (update-in [:reminder-calls call] assoc :status :changed :after after))))

(defmethod evolve* "reminders/failed" [state {:keys [data]}]
  (update-in state [:reminder-calls (:call data)] assoc :status :failed :error (:error data)))

(defmethod evolve* "reminders/revert-asked" [state {:keys [at data]}]
  (assoc-in state [:reminder-reverts (:change data)] {:message (:message data) :n (:n data) :at (inst at)}))

(defmethod evolve* "reminders/revert-refused" [state {:keys [data]}]
  (update state :reminder-reverts dissoc (:change data)))

(defmethod evolve* "files/moving" [state {:keys [seq at actor labels data] :as event}]
  (assoc-in state [:moves seq] (cond-> {:id seq :actor actor :at (inst at) :labels (union labels)
                                        :sources (event-sources event)
                                        :moves (:moves data) :status :moving :done [] :undone [] :removed []}
                                 ;; The folders the role was granted, as they were then; a call
                                 ;; from before this was recorded has none.
                                 (not-empty (:roots data)) (assoc :roots (vec (:roots data))))))

(defmethod evolve* "files/moved" [state {:keys [at labels data] :as event}]
  (update-in state [:moves (:call data)]
             #(-> % (assoc :status :moved :done (vec (:done data)) :stopped (:stopped data)
                           ;; The folders it left empty, which relay never removes.
                           :emptied (vec (:emptied data))
                           :finished-at (inst at))
                  (update :labels union labels)
                  (update :sources (fn [ss] (provenance/sources (concat ss (event-sources event))))))))

(defn- folders-by-call
  "The folders of a files/undone event's `entries`, by the call that made
  each: {:call :path} maps, or bare paths, which are the undone call's."
  [call entries]
  (for [e entries] (if (map? e) [(:call e) (:path e)] [call e])))

(defmethod evolve* "files/undone" [state {:keys [at data]}]
  ;; What undo removed, or kept because something new was in it, goes on
  ;; the call that made the folder, so no later undo sweeps it again.
  (let [mark (fn [state field entries]
               (reduce (fn [state [k d]]
                         (cond-> state (get-in state [:moves k]) (update-in [:moves k field] (fnil conj []) d)))
                       state (folders-by-call (:call data) entries)))]
    (-> state
        (update-in [:moves (:call data)]
                   #(-> % (update :undone (comp vec sort distinct concat) (:steps data))
                        (update :by-hand (comp vec sort distinct concat) (:by-hand data))
                        (assoc :undone-at (inst at) :undo-stopped (:stopped data))))
        (mark :removed (:removed data))
        (mark :kept (:kept data)))))

(defmethod evolve* "edit/writing" [state {:keys [seq at actor labels data] :as event}]
  (assoc-in state [:edits seq]
            (merge (select-keys data [:target :root :existed :before :after :from])
                   {:id seq :actor actor :at (inst at) :labels (union labels) :sources (event-sources event)
                    :status :writing :undone false})))

(defmethod evolve* "edit/written" [state {:keys [at data]}]
  (update-in state [:edits (:call data)] assoc :status :written :finished-at (inst at)))

(defmethod evolve* "edit/failed" [state {:keys [at data]}]
  (update-in state [:edits (:call data)] assoc :status :failed :why (:why data) :finished-at (inst at)))

(defmethod evolve* "edit/undone" [state {:keys [at data]}]
  (update-in state [:edits (:call data)] assoc :undone true :undone-at (inst at)))

(defmethod evolve* "note/written" [state {:keys [seq at data labels public]}]
  (let [{:keys [owner name text]} data]
    (assoc-in state [:notes owner name] {:owner owner :name name :text text :written-at (inst at)
                                         :labels (union labels) :version seq :public (true? public)})))

(defmethod evolve* "note/removed" [state {:keys [data]}]
  (update-in state [:notes (:owner data)] dissoc (:name data)))

(defmethod evolve* "journal/written" [state {:keys [seq at actor data labels public]}]
  (update-in state [:journals (:owner data)] (fnil conj [])
             {:id seq :owner (:owner data) :actor actor :text (:text data) :at (inst at) :labels (union labels)
              :public (true? public)}))

(defn- add-doc-version [state {:keys [seq at actor labels public]} path more]
  (update-in state [:docs path]
             (fn [d] (-> (assoc d :path path)
                         ;; The path is text too, chosen by whoever first wrote it.
                         (update :path-labels #(or % (union labels)))
                         (update :path-public #(if (some? %) % (true? public)))
                         (update :versions (fnil conj [])
                                 (merge {:seq seq :path path :at (inst at) :actor actor :labels (union labels)
                                         :public (true? public)}
                                        more))))))

(defmethod evolve* "doc/put" [state {:keys [data] :as event}]
  (add-doc-version state event (:path data) (cond-> {:content (:content data)}
                                              (:shown data) (assoc :shown (:shown data)))))

(defmethod evolve* "doc/removed" [state {:keys [data] :as event}]
  (add-doc-version state event (:path data) {:removed true}))

(defmethod evolve* "card/added" [state event]
  (update state :cards cards/add event))

(defmethod evolve* "card/changed" [state event]
  (update state :cards cards/change event))

(defmethod evolve* "place/added" [state event]
  (update state :places places/fold event))

(defmethod evolve* "place/moved" [state event]
  (update state :places places/fold event))

(defmethod evolve* "place/removed" [state event]
  (update state :places places/fold event))

;; --- decide

(defn- emit
  "Adds an event to a transaction being built, folding it into the
  transaction's state so later steps see it. The event carries the
  caller's labels, and `copied`, the labels of any text it copies from
  elsewhere."
  ([tx type data] (emit tx type data []))
  ([tx type data copied] (emit tx type data copied nil))
  ([{:keys [state now actor] :as tx} type data copied copied-sources]
   (let [event (cond-> {:seq (:next-seq state) :at (str now) :type type :actor actor
                        :labels (union (:labels tx) copied) :data data}
                 ;; What the writer read directly in its wake, when its
                 ;; command said (relay.provenance), with the sources of
                 ;; any text it copies: those given, else what the copied
                 ;; text's labels name.
                 (or (contains? tx :sources) (some? copied-sources))
                 (assoc :sources (provenance/sources (concat (:sources tx) (or copied-sources copied))))
                 ;; Only an item, and only from a public writer (decide).
                 (and (:public tx) (public-item-events type)) (assoc :public true))]
     (-> tx
         (assoc :state (evolve state event))
         (update :events conj event)))))

(defn- last-id [tx] (:seq (peek (:events tx))))

(defn- with-public
  "Runs (f tx) with the transaction's writer taken as public or not, as
  for text the dispatcher copies from elsewhere, and puts the writer back
  after."
  [tx public f]
  (assoc (f (assoc tx :public public)) :public (:public tx)))

(defn- copying!
  "The transaction for an item that copies text from `source`, an item:
  public only when both its writer and the source are. A writer who asked
  for public, such as the operator with --public, is refused rather than
  given a private item."
  [tx source what]
  (when (and (:public tx) (not (:public source)))
    (reject! :invalid (str what " would copy text that is not public, so it cannot be public."
                           " Write it again in full with --public instead.")))
  (assoc tx :public (boolean (and (:public tx) (:public source)))))

(def ^:private public-means
  "--public says that what you write may leave this machine: a public role's session can put it in a web search.")


(defn- require-text [value what]
  (when (blank? value) (reject! (str what " must not be empty.")))
  (str/trim value))

(defn usable-id? [id] (config/role-id? id))

(defn- tell
  "Tells the operator something: a message (relay.messages), routed by
  relay.edn's :messages at the time of the transaction. `origin` says
  what relay was telling, for relay's own records only; the operator
  never sees it. `items` are the message's paragraphs, or `sections`
  when it has more than one. `about` adds what the state remembers it
  told, and :labels, those of text the message copies."
  [{:keys [config now] :as tx} origin kind urgency subject items & {:as about}]
  (let [sections (or (:sections about) [{:items (vec (remove #(blank? (if (map? %) (:text %) %)) items))}])
        ;; Made to fit: what relay quotes has no limit, and a message
        ;; that threw here would undo the transaction telling it.
        msg (messages/message (messages/fit {:kind kind :urgency urgency :subject subject
                                             :sections sections :in-reply-to (:in-reply-to about)}))
        zone (some-> (:timezone config) ZoneId/of)
        settings (or (:messages config) messages/default-settings)
        ;; :only-channel answers on that one channel, at once, or on the
        ;; client alone when it is not a configured channel.
        only (:only-channel about)
        routed (if (contains? about :only-channel)
                 (assoc msg :route (if (contains? (:channels settings) only) [{:channel only :due (str now)}] []))
                 (messages/routed settings zone msg now))]
    (emit tx "message/created"
          (merge (dissoc about :labels :sections :in-reply-to :only-channel) {:origin origin} routed)
          (:labels about))))

(defn- quote-block [s] (str "> " (str/replace (str s) "\n" "\n> ")))

(defn- dead-letter-report [state {:keys [memo reason explanation attempts transcript-tail]}]
  (let [{:keys [from to subject body]} (get-in state [:memos memo])]
    (str "Memo " memo " to `" to "` from " from " was set aside.\n\n"
         (case reason
           "blocked" (str "They said they could not do it:\n\n" (quote-block explanation))
           "never-closed" (str "They were woken for it " attempts " times and never closed it.")
           "recipient-removed" "Its recipient was removed before it was closed.")
         (if (= "recipient-removed" reason)
           "\n\nGive the work to another role, or take it to the operator."
           (str "\n\nWork out why, then either fix the cause and run `relay retry " to
                "`, or take it to the operator."))
         "\n\n## The memo\n\n**" subject "**\n\n" body
         (when-not (blank? transcript-tail)
           (str "\n\n## End of the last transcript\n\n```\n" transcript-tail "\n```")))))

(defn- send-memo
  "Sends a memo. `copied` is the labels of text it copies, such as a
  routine's instructions, and `copied-sources` that text's sources, when
  known."
  ([tx m] (send-memo tx m []))
  ([tx m copied] (send-memo tx m copied nil))
  ([tx {:keys [from to subject body routine about links press]} copied copied-sources]
   (let [tx (emit tx "memo/sent" (cond-> {:from from :to to :subject subject :body body}
                                   routine (assoc :routine routine)
                                   ;; The operator's press of a button names it.
                                   press (assoc :press press)
                                   ;; A dead letter's memo names the letter it is about.
                                   about (assoc :about about)
                                   ;; A scout's memo names the links in it
                                   ;; that the web showed it, which stay live.
                                   (seq links) (assoc :links (vec links)))
                  copied copied-sources)]
     (if (= operator to)
       (tell tx "memo-for-operator" "note" "normal" subject
             [{:text body :refs [(str "[[memo:" (last-id tx) "]]")]}]
             :memo (last-id tx) :labels copied)
       tx))))

(def ^:private dead-letter-subject
  #"(?s)Dead letter: .*? could not finish \"(.*)\"")

(defn original-subject
  "The subject of the request a dead letter is about, however many dead
  letters wrap it: a dead letter's memo is titled `Dead letter: <role>
  could not finish \"<subject>\"`, and the handler's own dead letter of
  one wraps it again. Pure; idempotent."
  [subject]
  (loop [s (str subject)]
    (if-let [[_ inner] (re-matches dead-letter-subject s)]
      (recur inner)
      s)))

(defn- abandoned-why [letter]
  (case (:reason letter)
    "blocked" (str "It stopped, saying:\n\n" (quote-block (:explanation letter)))
    "never-closed" (str "It was tried " (:attempts letter) " times and never finished.")
    "recipient-removed" "Whoever was doing it was removed before it was done."))

(defn- request-of
  "The memo a chain of dead letters is about: a dead letter's memo names
  its letter (:about), whose memo may be a dead letter's memo in turn."
  [state m]
  (loop [m m seen #{}]
    (let [l (:about m)
          inner (when (and l (not (seen l))) (memo state (get-in state [:dead-letters l :memo])))]
      (if inner (recur inner (conj seen l)) m))))

(defn- told-about?
  "Whether `role` told the operator about memo `memo` itself, with
  tell_operator naming it (its `memo`). A message that names no memo, or
  another, stands for nothing it does not name."
  [state role memo]
  (boolean (and memo (some #(and (= role (:role %)) (= memo (:request %)) (= "told" (:origin %)))
                           (vals (:messages state))))))

(defn- escalate
  "Passes a fresh dead letter on. The operator's own request comes back to
  them at once, in one plain message, since they asked for it. Every dead
  letter goes as a memo to the dead letter handler, unless the memo was
  the handler's own or there is no handler; then the operator is told,
  by the request it is about, unless they were told of that already.
  A role that told the operator itself why it stopped, naming the memo,
  has said it: relay does not say it again."
  [{:keys [state config] :as tx} letter-id]
  (let [letter (get-in state [:dead-letters letter-id])
        {:keys [from to subject]} (memo state (:memo letter))
        handler (:dead-letter-handler config)
        title (str to " could not finish \"" subject "\"")
        report (dead-letter-report state letter)
        ;; A role that was removed cannot be retried.
        retry (when-not (= "recipient-removed" (:reason letter)) (str "To try again, run relay retry " to "."))
        ;; The report quotes the memo, and what the role said about it.
        m (memo state (:memo letter))
        copied (union (memo-labels state m) (ids-labels state [(:from m) to]) (:labels letter))
        operators? (= operator from)
        to-handler? (and handler (active-role? state handler) (not= handler to))
        told? (told-about? state to (:memo letter))
        relay-told? (and operators? (not told?))
        tx (if relay-told?
             (tell tx "work-abandoned" "alert" "normal" (str "Could not finish \"" subject "\"")
                   (vec (remove nil? [(abandoned-why letter) retry]))
                   :role to :dead-letter letter-id :labels copied)
             tx)]
    (cond
      to-handler?
      ;; The dispatcher writes it, so it is never public, whoever's call
      ;; set it off.
      (with-public tx false
        #(send-memo % {:from dispatcher :to handler :subject (str "Dead letter: " title)
                       :body (cond-> report
                               relay-told? (str "\n\nrelay has told the operator, so do not tell them again.")
                               told? (str "\n\n" to " has told the operator, so do not tell them again."))
                       :about letter-id}
                    copied
                    ;; It quotes the memo and what was said about it.
                    (concat (sources-of state (:id m) (:labels m)) (provenance/sources (:labels letter)))))

      operators? tx

      ;; The request a dead letter of a dead letter is about was the
      ;; operator's own, and they were told when it failed.
      (= operator (:from (request-of state m))) tx

      told? tx

      :else
      (let [nested? (some? (:about m))]
        (tell tx "work-abandoned" "alert" "normal" (str "Could not finish \"" (original-subject subject) "\"")
              [(abandoned-why letter)
               (when-not nested? (str "What was asked:\n\n" (quote-block (:body m))))
               retry]
              :role to :dead-letter letter-id :labels copied)))))

(defn- dead-letter
  "Dead-letters a memo. `copied` is the labels of the text in `more`, such
  as the end of a transcript."
  [tx memo-id reason copied & {:as more}]
  (let [tx (emit tx "memo/dead-lettered"
                 (merge {:memo memo-id :reason reason
                         :attempts (:attempts (memo (:state tx) memo-id))}
                        more)
                 copied)]
    (escalate tx (last-id tx))))

(declare public-actor? shown-path?)

(defn- authorize-registry!
  "Refuses a registry change from anyone but the operator or a role granted
  :may-add. A public role's session never changes the registry, whatever
  relay.edn says now, and is told so before anything is looked up, so the
  refusal says nothing about which roles exist."
  [{:keys [config actor] :as tx}]
  (when (public-actor? tx)
    (reject! :forbidden (str actor " is a public role, and a public role may not add, change or remove roles.")))
  (when-not (or (= operator actor) (config/may-add? config actor))
    (reject! :forbidden (str actor " may not add, change or remove roles."))))

(defn- active-role! [state id]
  (when-not (active-role? state id)
    ;; A removed role still exists, and its id is text its creator chose.
    (reject! :not-found (str "There is no role called " id ".") (id-labels state id))))

(defn- caller-role! [{:keys [state actor]}]
  (when-not (active-role? state actor)
    (reject! :forbidden (str "Only a role can do that, and " actor " is not one."))))

(defn- public-actor? [{:keys [state config actor session-wake]}]
  (public-caller? state config actor session-wake))

(defn- open-memo! [{:keys [state] :as tx} id]
  (let [m (memo state id)]
    ;; A public role cannot see a memo that is not public, so for it there
    ;; is no such memo.
    (when (or (nil? m) (and (public-actor? tx) (not (shown-to-public? m (memo-labels state m)))))
      (reject! :not-found (str "There is no memo " id ".")))
    (when-not (= :unread (:status m))
      (reject! :invalid (str "Memo " id " is not open; it is " (name (:status m)) ".")))
    m))

(def max-shown-links
  "The most links one command of a scout's may name as shown to it
  (relay.shown/max-links)."
  100)

(defmulti decide* (fn [_tx command] (:type command)))

(defmethod decide* :default [_ command]
  (reject! (str "Unknown command " (pr-str (:type command)) ".")))

(defn decide
  "The events a command produces. `ctx` has :now (an Instant no earlier than
  the state's last event) and :config. Throws a rejection when the command
  cannot be carried out."
  [state {:keys [actor labels] :as command} {:keys [now config]}]
  (when (and (:last-at state) (.isBefore ^Instant now (:last-at state)))
    (throw (ex-info "decide was given a time before the log's last event." {:now now})))
  (when-not (or (#{operator dispatcher} actor) (active-role? state actor))
    (reject! :forbidden (str "Unknown actor " (pr-str actor) ".")))
  ;; A label relay does not know could only be a mistake, and dropping it
  ;; would lose what it stands for, so the command is refused.
  (when-not (and (or (nil? labels) (sequential? labels)) (every? known-label? labels))
    (reject! (str "Unknown labels " (pr-str labels) "; relay knows only "
                  (str/join " and " (sort label-names)) ", and labels naming where something came from.")))
  (when (and (contains? command :sources)
             (not (and (sequential? (:sources command)) (every? provenance/source? (:sources command)))))
    (reject! "A command's sources are labels naming where something came from."))
  (when (and (contains? command :shown-links)
             (not (and (sequential? (:shown-links command)) (<= (count (:shown-links command)) max-shown-links)
                       (every? text/link? (:shown-links command)))))
    (reject! (str "A command's shown links are at most " max-shown-links " whole http or https addresses.")))
  (let [public-role (and (active-role? state actor) (public-caller? state config actor (:session-wake command)))]
    ;; A public role's session never holds private (agentloop forbids it),
    ;; so a call claiming it is refused before it can write anything.
    (when (and public-role (private? labels))
      (reject! :forbidden (str actor " is a public role, and this call came from a session holding private."
                               " relay refused it.")))
    (:events (decide* (cond-> {:state state :events [] :now now :config config :actor actor
                       :labels (union labels) :session-wake (:session-wake command)
                       ;; Whether what this command writes is public: the
                       ;; operator says so with --public, a public role's
                       ;; session is when it started public, and nobody
                       ;; else's ever is. A session that began before the
                       ;; role was made public may hold private text no
                       ;; label records, so its writes are not public.
                       ;; The wake is the one relay named in the tool
                       ;; command it gave the harness, so an old process
                       ;; cannot borrow a newer public wake's standing.
                       :public (boolean (cond (= operator actor) (true? (:public command))
                                              public-role (let [w (get-in state [:wakes (:session-wake command)])]
                                                            (and (= actor (:role w)) (= :running (:status w))
                                                                 (:public-session w)))
                                              :else false))}
                        (contains? command :sources) (assoc :sources (provenance/sources (:sources command)))
                        ;; What the web showed a scout's session, which only
                        ;; relay's tool command works out (relay.tools). No
                        ;; other actor's command makes a link live this way.
                        (and public-role (contains? command :shown-links))
                        (assoc :shown-links (vec (distinct (:shown-links command)))))
                      command))))

(defn run-command
  "decide, then fold the events into the state. Returns [state events]."
  [state command ctx]
  (let [events (decide state command ctx)]
    [(reduce evolve state events) events]))

;; roles

(defn- script-without-grants!
  "A :script harness gets no tools, so a role granted any may not run on one."
  [config id harness]
  (let [g (config/grants config id)]
    (when (and (= :script (get-in config [:harnesses (keyword harness) :kind]))
               (or (seq (:tools g)) (:may-add g) (:public g)))
      (reject! (str id " is granted tools or made public in relay.edn, and a :script harness gets no"
                    " tools and can claim any labels. Choose another harness or take the grants away.")))))

(defn- public-role-text!
  "Refuses a public role's id, title or instructions unless the operator
  writes them with --public: the role is shown them in every wake, and a
  role's session may carry private details it was never labelled for (the
  operator's AGENTS.md)."
  [{:keys [config actor public]} id]
  (when (and (public-role? config id) (not (and (= operator actor) public)))
    (reject! :forbidden (str id " is a public role, so only the operator writes its id, title and instructions,"
                             " with --public. " public-means))))

(defmethod decide* :role/add [{:keys [state config actor] :as tx}
                              {{:keys [id title reports-to harness model] :as args} :args}]
  (authorize-registry! tx)
  (when-not (usable-id? id)
    (reject! (str "A role id is lower case letters, digits and hyphens, starting with "
                  "a letter, and not one of " (str/join ", " (sort reserved-ids)) ".")))
  (when (role state id)
    (reject! :conflict (str "The id " id " is already taken; ids are never reused.") (id-labels state id)))
  (let [reports-to (or reports-to (when (not= operator actor) actor))]
    (when (and reports-to (not (active-role? state reports-to)))
      (reject! :not-found (str "There is no role called " reports-to " to report to.")
               (id-labels state reports-to)))
    (when (and harness (not (contains? (:harnesses config) (keyword harness))))
      (reject! (str "No harness called " harness " is configured.")))
    (script-without-grants! config id (or harness (some-> (:default-harness config) name)))
    (public-role-text! tx id)
    (emit tx "role/added" {:id id
                           :title (if (blank? title) id (str/trim title))
                           :instructions (require-text (:instructions args) "A role's instructions")
                           :reports-to reports-to :harness harness :model model})))

(defmethod decide* :role/update [{:keys [state config actor] :as tx} {{:keys [id] :as args} :args}]
  (authorize-registry! tx)
  (active-role! state id)
  (when (= id actor) (reject! :forbidden "A role may not change its own instructions."))
  (let [changes (select-keys args [:title :instructions :reports-to :harness :model])]
    (when (empty? changes) (reject! "Nothing to change."))
    (when (contains? changes :instructions) (require-text (:instructions changes) "A role's instructions"))
    (when-let [h (:harness changes)]
      (when-not (contains? (:harnesses config) (keyword h))
        (reject! (str "No harness called " h " is configured.")))
      (script-without-grants! config id h))
    (when-let [r (:reports-to changes)] (active-role! state r))
    (when (or (contains? changes :title) (contains? changes :instructions))
      (public-role-text! tx id))
    (emit tx "role/updated" (assoc changes :id id))))

(defmethod decide* :role/remove [{:keys [state actor] :as tx} {{:keys [id]} :args}]
  (authorize-registry! tx)
  (active-role! state id)
  (when (= id actor) (reject! :forbidden "A role may not remove itself."))
  ;; An idle conversation still runs in its own process, so it counts.
  (when (open? state id) (reject! :busy (str id " is running now; remove it once it stops.") (id-labels state id)))
  (as-> tx tx
    (reduce (fn [tx {:keys [name]}] (emit tx "routine/removed" {:owner id :name name}))
            tx (active-routines state id))
    (emit tx "role/removed" {:id id})
    (reduce (fn [tx m] (dead-letter tx (:id m) "recipient-removed" []))
            tx (unread-memos state id))))

;; memos

(defn- operator-public!
  "Refuses what the operator writes for a public role without --public:
  the role may send it out, so the operator has to say it may."
  [{:keys [actor config] :as tx} role what]
  (when (and (= operator actor) (public-role? config role) (not (:public tx)))
    (reject! :invalid (str role " is a public role, so " (str/lower-case what) " for it needs --public. "
                           public-means))))

(defn- sent-to-by?
  "Whether `role` was sent a public memo by `sender` that it may be
  shown: then it knows the sender's id, and may answer it."
  [state role sender]
  (boolean (some #(and (= role (:to %)) (= sender (:from %)) (shown-to-public? % (memo-labels state %)))
                 (vals (:memos state)))))

(defmethod decide* :memo/send [{:keys [state actor] :as tx} {{:keys [to subject body]} :args}]
  ;; A public role knows only the roles whose text the operator wrote, and
  ;; those that wrote to it.
  (when (and (public-actor? tx) (not= operator to) (not (role-text-public? state to))
             (not (sent-to-by? state actor to)))
    (reject! :not-found (str "There is no role called " to ".")))
  (when-not (or (= operator to) (active-role? state to))
    (let [main (get-in tx [:config :dead-letter-handler])]
      (reject! :not-found (str "There is no role called " to "."
                               ;; The operator's habit or the help's
                               ;; example may name the steward by its
                               ;; default id.
                               (when (and (= operator actor) (string? main) (not= main to) (active-role? state main))
                                 (str " Your main role is " main ": relay memo " main " -s <subject> -m <text>.")))
               (id-labels state to))))
  (let [subject (require-text subject "A memo's subject")
        body (require-text body "A memo's body")]
    (when (str/includes? subject "\n") (reject! "A memo's subject is one line."))
    (when (> (count subject) 200) (reject! "A memo's subject is at most 200 characters."))
    (operator-public! tx to "A memo")
    ;; A role that edits files never holds outside text (relay.edit): a
    ;; memo that carries some is not delivered to it, so the split by task
    ;; holds for what other roles send as well as for what relay.edn grants.
    (when (and (not= operator to) (seq (:edit (config/grants (:config tx) to)))
               (or (public-actor? tx) (provenance/outside? (:labels tx))))
      (reject! :forbidden (str to " edits your files, so it is sent nothing that carries text from outside, and"
                               " this memo does. Send it only what you worked out from your own files, or ask the"
                               " operator.")))
    (cond
      ;; A scout's memo comes from the web, whatever its session has read
      ;; so far.
      ;; The links in it that the web showed its session, whole, stay live
      ;; (relay.shown/links). Only a link written in the memo counts, so a
      ;; caller cannot make one live that the memo does not show.
      (public-actor? tx)
      (send-memo tx {:from actor :to to :subject subject :body body
                     :links (filter #(or (str/includes? subject %) (str/includes? body %)) (:shown-links tx))}
                 [contaminated-label]
                 (conj (vec (:sources tx)) "search:web"))
      ;; A house role's memo to a scout is public as written (decision 6):
      ;; the role chose what to put in it, and nobody signs it off. Its
      ;; session's other labels stay as provenance. The sender's id goes
      ;; with it even when it was written in private (memo-labels), so the
      ;; scout can answer; its title and instructions do not.
      (and (active-role? state actor) (not= operator actor) (public-role? (:config tx) to))
      (-> (send-memo (assoc tx :public true :labels (remove-private (:labels tx)))
                     {:from actor :to to :subject subject :body body})
          (assoc :public (:public tx) :labels (:labels tx)))
      (and (not= operator actor) (public-role? (:config tx) to) (not (:public tx)))
      (reject! :forbidden (str to " works on the open web, and a memo from " actor " could carry your"
                               " private things to it, so it was not sent."))
      :else
      (send-memo tx {:from actor :to to :subject subject :body body}))))

(defn- reply-memo?
  "Whether memo `id` is the operator's answer to a message (record-reply),
  which the role answers with tell_operator."
  [state id]
  (contains? (:reply-memos state) id))

(defn operator-request?
  "Whether memo `id` is the operator's own request: from them, and not
  their answer to a message. What its role closes it with is sent to them
  as a reply (decide :memo/close)."
  [state id]
  (boolean (and (= operator (:from (memo state id))) (not (reply-memo? state id)))))

(defn prompt-memos
  "The memos `ids` as a wake's prompt shows them, each operator's request
  marked :request?."
  [state ids]
  (for [id ids :let [m (memo state id)] :when m]
    (cond-> m (operator-request? state id) (assoc :request? true))))

(defn- tell-request-done
  "Tells the operator what came of her request `m`, closed with
  `outcome`: a quiet reply routed like any other. It quotes the
  request's subject, so it carries the memo's labels with the closer's
  own."
  [{:keys [state actor] :as tx} m outcome]
  (tell tx "request-done" "reply" "low" (str "Re: " (:subject m)) [outcome] :role actor :request (:id m)
        :labels (memo-labels state m)))

(defn- held-in
  "The wake that a role's call came from, when it is that role's and
  running, so what the call would tell the operator can wait for its end."
  [{:keys [state actor session-wake]}]
  (let [w (get-in state [:wakes session-wake])]
    (when (and w (= actor (:role w)) (= :running (:status w))) (:id w))))

(defmethod decide* :memo/close [{:keys [state actor] :as tx} {{:keys [memo outcome]} :args}]
  (let [m (open-memo! tx memo)
        outcome (require-text outcome "The outcome")
        ;; The operator's own request: what came of it is her answer,
        ;; unless the role has told her about it, naming it. A public role
        ;; reports back by memo.
        request? (and (= operator (:from m)) (not= operator actor) (not (public-actor? tx))
                      (not (reply-memo? state memo)) (not (told-about? state actor memo)))
        wake (when request? (held-in tx))]
    (when-not (or (= actor (:to m)) (= operator actor))
      (reject! :forbidden (str "Memo " memo " is not addressed to " actor ".")))
    (cond
      ;; In a wake it waits for the wake's end (tell-held-replies), so a
      ;; tell_operator later in the same wake that names it is the one
      ;; message she gets.
      wake (emit tx "memo/closed" {:memo memo :outcome outcome :reply-held wake})
      request? (tell-request-done (emit tx "memo/closed" {:memo memo :outcome outcome}) (assoc m :id memo) outcome)
      :else (emit tx "memo/closed" {:memo memo :outcome outcome}))))

(defn- tell-held-replies
  "At the end of wake `wake-id`, or of a turn of it, tells the operator
  what came of each of her requests its role closed in it, as the
  closer would have at the close, except those a tell_operator call
  named (told-about?, wherever in the wake it came) and those told
  already."
  [{:keys [state] :as tx} wake-id]
  (let [told (set (keep #(when (= "request-done" (:origin %)) (:request %)) (vals (:messages state))))]
    (reduce (fn [tx {:keys [id closed-by outcome outcome-labels outcome-sources] :as m}]
              (if (or (told id) (told-about? (:state tx) closed-by id))
                tx
                (-> (assoc tx :actor closed-by :labels (union outcome-labels) :public false)
                    (cond-> (some? outcome-sources) (assoc :sources outcome-sources)
                            (nil? outcome-sources) (dissoc :sources))
                    (tell-request-done (assoc m :id id) outcome)
                    (assoc :actor (:actor tx) :labels (:labels tx) :public (:public tx))
                    (cond-> (contains? tx :sources) (assoc :sources (:sources tx))
                            (not (contains? tx :sources)) (dissoc :sources)))))
            tx
            (sort-by :id (filter #(and (= wake-id (:reply-held %)) (= :read (:status %)))
                                 (map (fn [[id m]] (assoc m :id id)) (:memos state)))))))

(defmethod decide* :memo/block [{:keys [actor] :as tx} {{:keys [memo explanation]} :args}]
  (caller-role! tx)
  (let [m (open-memo! tx memo)]
    (when-not (= actor (:to m))
      (reject! :forbidden (str "Memo " memo " is not addressed to " actor ".")))
    (dead-letter tx memo "blocked" [] :explanation (require-text explanation "The explanation"))))

(defmethod decide* :memo/retry [{:keys [state config actor] :as tx} {{:keys [role]} :args}]
  ;; Dead letters quote other roles' memos, so a public session never
  ;; handles them, whatever relay.edn says now.
  (when (public-actor? tx)
    (reject! :forbidden (str actor " is a public role, and a public role may not requeue dead letters.")))
  (when-not (or (= operator actor) (= actor (:dead-letter-handler config))
                (config/may-add? config actor))
    (reject! :forbidden (str actor " may not requeue dead letters.")))
  (active-role! state role)
  ;; A routine's run that has since been replaced by a newer run of the same
  ;; routine is not brought back, or the routine would have two open runs.
  ;; It is marked superseded instead, which closes its dead letter.
  (reduce (fn [tx {:keys [id routine]}]
            (let [latest (when routine (:last-memo (routine-of-memo state role routine)))]
              (if (and routine latest (not= latest id))
                (emit tx "memo/superseded" {:memo id :by latest})
                (emit tx "memo/requeued" {:memo id}))))
          tx (dead-memos state role)))

;; routines

(def ^:private routine-name-pattern #"[a-z0-9][a-z0-9-]{0,47}")

(defn- owner-for
  "Whose routines, notes or journal a command is about: the calling role's
  own, or for the operator, the role named."
  [{:keys [state actor]} owner what]
  (let [owner (if (= operator actor) owner actor)]
    (when-not (and owner (active-role? state owner))
      (reject! :forbidden (if (= operator actor)
                            (str "Name the role the " what " belongs to.")
                            (str "Only a role has " what "s."))))
    owner))

(defn- routine-owner [tx owner] (owner-for tx owner "routine"))

(defmethod decide* :routine/write [tx {{:keys [owner name schedule instructions]} :args}]
  (let [owner (routine-owner tx owner)]
    (operator-public! tx owner "A routine")
    (when-not (and (string? name) (re-matches routine-name-pattern name))
      (reject! "A routine name is lower case letters, digits and hyphens."))
    (when-not (schedule/parse schedule)
      (reject! :invalid (str "Not a schedule relay understands: " (pr-str schedule) ". Use every 30m, "
                    "every 2h, every 1d, daily 07:30, weekly mon 09:00 or once 2026-10-08 09:00.")))
    (let [last-run (memo (:state tx) (:last-memo (routine (:state tx) owner name)))
          tx (emit tx "routine/written" {:owner owner :name name
                                         :schedule (schedule/render (schedule/parse schedule))
                                         :instructions (require-text instructions "A routine's instructions")})]
      ;; A public role cannot see or close an open run that is not public,
      ;; which would keep the rewritten routine from firing. The rewrite
      ;; replaces it.
      (if (and last-run (= :unread (:status last-run)) (public-role? (:config tx) owner)
               (not (shown-to-public? last-run (memo-labels (:state tx) last-run))))
        (emit tx "memo/closed" {:memo (:id last-run)
                                :outcome (str "Replaced when the routine " name " was rewritten: this run was"
                                              " not public, so " owner " could not see it.")})
        tx))))

(defmethod decide* :routine/remove [{:keys [state] :as tx} {{:keys [owner name]} :args}]
  (let [owner (routine-owner tx owner)
        r (routine state owner name)]
    (when-not (and (= :active (:status r))
                   ;; A public role knows only its public routines.
                   (or (not (public-actor? tx)) (shown-to-public? r (item-labels r))))
      (reject! :not-found (str owner " has no routine called " name ".")))
    (emit tx "routine/removed" {:owner owner :name name})))

;; waking

(defn- dispatcher-only! [{:keys [actor]}]
  (when-not (= dispatcher actor)
    (reject! :forbidden "Only the dispatcher does that.")))

(defn- own-first
  "The memos a wake takes: those with no outside source (the operator's
  own, her verified replies, routines, roles' work) in a wake of their
  own when any are waiting, and the rest, the mailbox, GitHub and
  calendar, in the next. A wake's work is shaped by every memo it read,
  so a request of hers taken with a stranger's mail would read as drawn
  on that mail."
  [state memos]
  (let [{own false outside true} (group-by #(provenance/outside? (sources-of state (:id %) (:labels %))) memos)]
    (if (seq own) (vec own) (vec outside))))

(defn- start-wake
  "What :wake/start does once the role is known to be free."
  [{:keys [state config now actor] :as tx} {{role-id :role :keys [note dispatched chat pid pid-start]} :args}]
  (let [harness (harness-of state config role-id)]
    (when dispatched
      (when (paused-until state harness now) (reject! :paused (str harness " is paused.")))
      (when (running-away? state role-id config now)
        (reject! :runaway (str role-id " has been stopped by the runaway guard.")))
      (when (waiting-on-tools? state role-id now)
        (reject! :paused (str role-id "'s tools could not be set up."))))
    ;; A conversation with the operator holds the role only while a turn
    ;; of it runs, and carries no memos: what the role does with them
    ;; there is up to the conversation, and nothing counts against them
    ;; when it ends.
    (when (and chat (not= operator actor))
      (reject! :forbidden "Only the operator can open a conversation."))
    (let [;; A wake starts with the memos the role may be shown, in a fresh
          ;; session unless the last one was cut short.
          memos (own-first state
                           (cond chat []
                                 dispatched (waiting-memos state config role-id now)
                                 :else (deliverable-memos state config role-id)))
          public (public-role? config role-id)
          ;; A session from before a public role was public is not carried
          ;; on as one: it may hold private text that no label records.
          before-public? #(and public % (not (get-in state [:wakes % :public-session])))
          interrupted (let [w (:interrupted-wake (role state role-id))]
                        (when-not (before-public? w) w))
          ;; A note the operator wrote with --public may go where the role
          ;; sends things; the conversation's own note is relay's.
          note-public (boolean (and (not chat) (not (blank? note)) (:public tx)))]
      (when (and public (not chat) (not (blank? note)) (not note-public))
        (reject! :invalid (str role-id " is a public role, so a note for it needs --public. " public-means)))
      (when-let [why (unwakeable-reason state config role-id)]
        (reject! :invalid (str role-id " is a public role and cannot run as one: " why)))
      ;; The last line: nothing private goes into a public role's prompts.
      (when (and public (private? (wake-labels state config {:role role-id :memos (mapv :id memos) :note note
                                                             :note-public note-public :chat chat})))
        (reject! :invalid (str role-id " is a public role, and its prompts would hold private data.")))
      (if (and (empty? memos) (blank? note) (not chat))
        tx
        (emit tx "wake/started" (cond-> {:role role-id :memos (mapv :id memos) :note note
                                         :resumes (when-not chat interrupted)
                                         :harness harness :pid pid :pid-start pid-start}
                                  note-public (assoc :note-public true)
                                  public (assoc :public-session true)
                                  chat (assoc :chat true)))))))

(defmethod decide* :wake/start [{:keys [actor] :as tx} {{role-id :role :keys [chat]} :args :as command}]
  (when-not (#{dispatcher operator} actor)
    (reject! :forbidden "Only the operator or the dispatcher wakes a role."))
  (active-role! (:state tx) role-id)
  (when (and chat (not= operator actor))
    (reject! :forbidden "Only the operator can open a conversation."))
  ;; A role keeps several conversations open. One may open while a wake
  ;; works: its first turn waits for the wake to end. A wake starts while
  ;; a conversation is open, but not while a turn of one runs.
  (if chat
    (when (>= (count (open-conversations (:state tx) role-id)) max-open-conversations)
      (reject! :busy (str role-id " already has " max-open-conversations " conversations open. End one first.")
               (id-labels (:state tx) role-id)))
    (when (busy? (:state tx) role-id)
      (reject! :busy (str role-id " is already running.") (id-labels (:state tx) role-id))))
  (start-wake tx command))

(defn- settle-memos
  "Deals with each memo a wake carried that is still open. The role never
  closed it, so the attempt failed, however the harness exited."
  [{:keys [config now] :as tx} wake said]
  (reduce (fn [{:keys [state] :as tx} memo-id]
            (let [m (memo state memo-id)
                  attempt (inc (:attempts m))]
              (cond
                (not= :unread (:status m)) tx
                (>= attempt (:max-attempts config))
                (-> tx
                    (emit "memo/attempt-failed" {:memo memo-id :attempt attempt :retry-at nil
                                                 :wake (:id wake)})
                    (dead-letter memo-id "never-closed" (:said-labels tx)
                                 :transcript-tail said :wake (:id wake)))
                :else
                (emit tx "memo/attempt-failed"
                      {:memo memo-id :attempt attempt :wake (:id wake)
                       :retry-at (str (.plusSeconds ^Instant now
                                                    (config/retry-delay-seconds config attempt)))}))))
          tx (:memos wake)))

(defn harness-attention-items
  "What the operator is told when a harness needs them. A local failure
  (agentloop would not start, or relay.edn names no such harness) is
  theirs to fix on this machine, and nothing changes until they do; a
  model service's refusal (a key it does not take, billing) is told as
  the service's. Either way the work waits and relay tries again. Pure."
  [said local?]
  (if local?
    [(str "relay could not start its model runner on this machine:\n\n" (quote-block said))
     (str "Nothing has been dropped: the work waits. It will not start until this is fixed here;"
          " then it carries on at the next try, and relay status shows when that is.")]
    [(str "The model service said:\n\n" (quote-block said))
     (str "Nothing has been dropped: the work waits. If the key or account needs fixing, fix it;"
          " relay tries again on its own, and relay status shows when.")]))

(defn- note-harness
  "Records what a run says about its harness. A run that got to work clears
  any pause. A limit pauses until its reset, or for the probe interval when
  none was given. Being unreachable or needing a person pauses for a wait
  that doubles with each failed try. The operator is told at once when a
  person is needed, and once when an outage outlasts their patience."
  [{:keys [state config ^Instant now] :as tx} harness outcome resets-at said local?]
  (let [h (get-in state [:harnesses harness])]
    (if (= "ran" outcome)
      (if (and h (or (:paused-until h) (pos? (or (:failed-tries h) 0)) (:down-since h)))
        (emit tx "harness/recovered" {:harness harness})
        tx)
      (let [tries (if (= "limited" outcome) (or (:failed-tries h) 0) (inc (or (:failed-tries h) 0)))
            resets (inst resets-at)
            until (if (= "limited" outcome)
                    (if (and resets (after? resets now))
                      resets
                      (.plusSeconds now (* 60 (:limit-probe-minutes config))))
                    (.plusSeconds now (config/retry-delay-seconds config tries)))
            down-since (or (:down-since h) now)
            tx (emit tx "harness/paused" (cond-> {:harness harness :reason outcome :until (str until)
                                                  :failed-tries tries :down-since (str down-since)}
                                           ;; Why it needs someone, for relay status.
                                           (= "needs-attention" outcome) (assoc :said (str said) :local local?)))
            told? (:operator-told h)]
        (cond
          (and (= "needs-attention" outcome) (not told?))
          (tell tx "harness-needs-attention" "alert" "high" "relay needs you before it can work"
                (harness-attention-items said local?)
                :harness harness :labels (:said-labels tx))
          :else tx)))))

(defn- tell-refusals
  "Tells the operator about what agentloop kept from a public role's
  session for carrying their private things: a session that would not
  start, and tool results it refused. Names the tools, never what they
  returned."
  [{:keys [state] :as tx} wake {:keys [refused forbidden]}]
  (let [role (:role wake)
        tools (sort (distinct (keep #(when (and (map? %) (string? (:tool %))) (:tool %)) (when (sequential? refused) refused))))
        forbidden (when (sequential? forbidden) (filterv label-names forbidden))]
    (cond-> tx
      (seq forbidden)
      (tell "session-forbidden" "alert" "normal" "Some web work did not start"
            ["It would have carried your private things to the web, so it did not run. It starts afresh next time."]
            :role role :labels (id-labels state role))
      (seq tools)
      (tell "result-refused" "alert" "low" "Something private was kept off the web"
            [(str (str/join ", " tools) " returned your private things during web work, so "
                  (if (next refused) "they were" "it was") " held back.")]
            :role role :labels (id-labels state role)))))

(defn wake-usage
  "Token counts as a wake records them, {:input :output :cache-read
  :cache-write}, each a whole number of zero or more, or nil when `u` is
  not that."
  [u]
  (when (and (map? u) (= #{:input :output :cache-read :cache-write} (set (keys u)))
             (every? #(and (integer? %) (>= % 0)) (vals u)))
    (into {} (map (fn [[k v]] [k (long v)])) u)))

(defn wake-cost
  "A cost in US dollars as a wake records it, or nil when `x` is not a
  finite amount of zero or more."
  [x]
  (when (and (number? x) (Double/isFinite (double x)) (>= (double x) 0.0))
    (double x)))

(defn spend-rows
  "What the roles' model calls cost, as relay.spend counts it: every wake,
  and every call that named a conversation, which is no wake."
  [state]
  (concat (vals (:wakes state)) (:naming-spend state)))

(defn- warn-of-spend
  "Tells the operator when the week's spend, all roles together, reaches
  80% of the weekly budget and when it reaches 100%, once each a week. A
  wake that passes both at once tells only 100%. A warning only: relay
  never stops or slows a role for what it costs."
  [{:keys [state config now] :as tx}]
  (if-let [budget (get-in config [:budget :weekly-usd])]
    (let [{:keys [week cost-usd]} (spend/this-week (spend-rows state) (config/zone config) now)
          percent (spend/threshold-reached budget cost-usd (get-in state [:budget-told (str week)]))
          usd #(format "$%.2f" (double %))]
      (if-not percent
        tx
        (tell tx "budget-reached" "alert" "normal"
              (if (= 100 percent)
                "relay has spent its weekly budget"
                (str "relay has spent " percent "% of its weekly budget"))
              [(str "relay has spent " (usd cost-usd) " this week, from Monday " week
                    ", against a weekly budget of " (usd budget) ". Nothing is stopped or slowed;"
                    " relay status shows where it went.")]
              :week (str week) :percent percent)))
    tx))

(defn role-wrote-in-wake?
  "True when `role` itself wrote one of `entries` after `wake` started. An
  entry the operator or relay wrote in the role's journal does not count."
  [entries wake role]
  (boolean (some #(and (> (:id %) (:id wake)) (= role (:actor %))) entries)))

(defn- journal-cut-short
  "Writes a journal entry for a role whose wake was cut short at its
  deadline before it wrote one, so its next wake knows: when, and which
  memos the wake had. It quotes their subjects, so it carries their
  labels, and it is public only when the wake was a public session and
  every memo it quotes is public."
  [{:keys [state config now] :as tx} wake]
  (let [role (:role wake)
        ms (keep #(memo state %) (:memos wake))
        wrote? (role-wrote-in-wake? (journal state role nil) wake role)]
    (if (or (:chat wake) wrote?)
      tx
      (let [copied (apply union (map #(carried-memo-labels state %) ms))
            public (boolean (and (:public-session wake) (not (private? (union (:labels tx) copied)))
                                 (every? :public ms)))
            at (.format (.atZone ^Instant now (config/zone config)) (DateTimeFormatter/ofPattern "yyyy-MM-dd HH:mm"))
            text (str "Written by relay: this wake was cut short at its deadline, at " at
                      ", before you wrote a journal entry. "
                      (if (seq ms)
                        (str "It had " (if (next ms) "memos " "memo ")
                             (str/join ", " (for [m ms] (str (:id m) " (" (:subject m) ")")))
                             ". ")
                        "It had no memos. ")
                      "Check what was done before carrying on.")]
        (with-public tx public #(emit % "journal/written" {:owner role :text text} copied))))))

(defn wake-tools-error
  "Why a role's MCP tools could not be set up, as a wake records it:
  {:message} with any of :server, :tool, :pinned and :got, all strings, or
  nil when `e` is not that."
  [e]
  (when (and (map? e) (string? (:message e)) (not (blank? (:message e))))
    (into {} (filter (fn [[k v]] (and (#{:message :server :tool :pinned :got} k) (string? v)))) e)))

(defn- record-pins
  "Remembers the definition digest of each MCP tool a wake's session
  pinned that relay has not seen before (trust on first use, as SSH's
  known_hosts). Every later request names it, so any session, of any
  role, that is offered another definition stops, and relay takes the new
  one for the next (tools-unavailable)."
  [{:keys [state config] :as tx} wake pins]
  (if (or (:chat wake) (not (map? pins)))
    tx
    (reduce (fn [tx [tool digest]]
              (let [tool (if (keyword? tool) (name tool) tool)]
                (if (and (string? tool) (string? digest) (re-matches #"[0-9a-f]{64}" digest)
                         (config/mcp-tool? (get-in config [:tools tool]))
                         (nil? (tool-pin (:state tx) tool)))
                  (emit tx "tool/pinned" {:tool tool :digest digest})
                  tx)))
            tx (sort-by (comp str key) pins))))

(defn- tools-unavailable
  "Records that a wake's MCP tools could not be set up. When a tool's
  definition changed under the session (the session pinned another),
  relay takes the new definition, tells the operator, and the role's next
  wake starts a fresh session with it. When it changes again before the
  role has run since, as a server whose description carries a timestamp
  does, relay still takes it but tries the role again only after a wait
  that doubles, and says nothing more: one notification per streak, and
  no agentloop started on every tick. When relay.edn's :digest pins the
  old one, the operator must change :digest: until then the role is tried
  again after a wait that doubles, as for any other failure."
  [{:keys [state config ^Instant now] :as tx} wake session {:keys [message server tool pinned got]}]
  (let [role (:role wake)
        before (get-in state [:roles role :tools-unavailable])
        changed (boolean (and pinned got))
        mcp (and tool (config/mcp-tool? (get-in config [:tools tool])))
        config-pin (get-in config [:tools tool :digest])
        ;; relay.edn's :digest is the operator's own pin, which relay never
        ;; moves.
        takes-new (and changed mcp (nil? config-pin) (string? got) (re-matches #"[0-9a-f]{64}" got))
        ;; It changed under this role's last session too.
        again (and takes-new (= tool (get-in state [:roles role :tool-changed])))
        back-off (fn [tx]
                   (let [tries (inc (or (:tries before) 0))
                         retry-at (.plusSeconds now (config/retry-delay-seconds config tries))]
                     (emit tx "role/tools-unavailable" (cond-> {:role role :wake (:id wake) :session session
                                                                :tries tries :retry-at (str retry-at)}
                                                         server (assoc :server server)
                                                         tool (assoc :tool tool)))))]
    (cond
      (and takes-new (= got (tool-pin state tool)))
      ;; Taken already, when another session stopped on the same change.
      tx

      again
      (-> tx (emit "tool/pinned" {:tool tool :digest got :role role}) back-off)

      takes-new
      (-> tx
          (emit "tool/pinned" {:tool tool :digest got :role role})
          (tell "tool-changed" "note" "normal" (str tool " changed")
                [(str "The service behind " tool " now describes it differently, and relay uses the new"
                      " version from now on.")]
                :role role :labels (:said-labels tx)))

      :else
      (let [tx (back-off tx)]
        (if before
          tx
          (tell tx "tools-unavailable" "alert" "normal" "Some work could not start: a connection failed"
                [(str "It said:\n\n" (quote-block message))
                 (if (and changed config-pin)
                   (str "What " tool " says it does no longer matches the :digest in relay.edn."
                        " Check the change. To take it, set :digest to " got ".")
                   (str "Nothing ran and nothing is dropped. relay tries again after a wait"
                        " that doubles each time; relay wake " role " tries at once."))]
                :role role :labels (:said-labels tx)))))))

(defn- tell-shown
  "Tells the operator what a wake showed them, by path only: a display's
  title and body are its tool's text. A conversation's operator saw them
  as they came, so they are not told again."
  [tx wake shown]
  (let [paths (when (sequential? shown) (vec (distinct (filter #(and (string? %) (shown-path? %)) shown))))]
    (if (or (empty? paths) (:chat wake))
      tx
      (tell tx "shown" "note" "normal" (str "I found " (count paths) (if (= 1 (count paths)) " thing" " things") " for you")
            nil
            :sections [{:items [(str "Read " (if (= 1 (count paths)) "it" "them") " with relay doc:")]}
                       {:list true :items (vec (for [p paths]
                                                 {:text (str "relay doc " p)
                                                  :refs [(str "[[shown:" (subs p (count "shown/")) "]]")]}))}]
            :role (:role wake)))))

(def stop-reasons
  "How a conversation's turn can end: ACP's stop reasons, \"error\" when
  the agent answered the prompt with an error, \"ended\" when the
  conversation ended during the turn, and \"other\", which anything
  else is kept as, so the log holds none of an agent's own text here."
  #{"end_turn" "max_tokens" "max_turn_requests" "refusal" "cancelled" "error" "ended" "other"})

(defn- end-turn
  "Ends the turn running in a conversation."
  [{:keys [state] :as tx} wake-id stop-reason]
  (let [{:keys [role turns]} (get-in state [:wakes wake-id])]
    (-> (emit tx "conversation/turn-ended" {:wake wake-id :role role :turn turns
                                            :stop-reason (if (stop-reasons stop-reason) stop-reason "other")})
        (tell-held-replies wake-id))))

(defn- end-wake [{:keys [state config] :as tx} wake-id {:keys [outcome exit crashed cut-short session sessions said local
                                                              transcript resets-at labels usage cost-usd
                                                              tools-error pins shown]
                                                       :as report}]
  (let [wake (get-in state [:wakes wake-id])
        tools-error (when (and (= "needs-attention" outcome) (not (:chat wake)))
                      (wake-tools-error tools-error))
        ;; What the session said is its own text, with the labels it had
        ;; gathered by the end: as its harness reports them, or when it
        ;; does not, every label it could have gathered.
        tx (assoc tx :said-labels (if (and (sequential? labels) (every? known-label? labels))
                                    (union labels)
                                    (session-labels-bound state config (:role wake))))]
    (when-not (harness-outcomes outcome)
      (reject! (str "Unknown harness outcome " (pr-str outcome) ".")))
    ;; A conversation records every session it used, in order, instead of
    ;; the one session a wake resumes from.
    (when (some? sessions)
      (when-not (and (sequential? sessions) (every? #(and (string? %) (not (blank? %))) sessions))
        (reject! (str "Sessions must be a list of session ids, not " (pr-str sessions) ".")))
      (when-not (:chat wake)
        (reject! "Only a conversation records a list of sessions.")))
    (as-> tx tx
      ;; A conversation that ends during a turn ends the turn first.
      (if (in-turn? wake) (end-turn tx wake-id "ended") tx)
      (emit tx "wake/ended" (cond-> {:wake wake-id :outcome outcome :exit exit :crashed (boolean crashed)
                                     :cut-short (boolean cut-short) :session session :said said
                                     :transcript transcript}
                              (some? sessions) (assoc :sessions (vec sessions))
                              (wake-usage usage) (assoc :usage (wake-usage usage))
                              (wake-cost cost-usd) (assoc :cost-usd (wake-cost cost-usd))
                              tools-error (assoc :tools-error tools-error))
            (:said-labels tx))
      (tell-held-replies tx wake-id)
      (record-pins tx wake pins)
      ;; Tools that could not be set up are the role's trouble, not its
      ;; harness's: no model was called.
      (if tools-error
        (tools-unavailable tx wake session tools-error)
        (note-harness tx (:harness wake) outcome resets-at said (true? local)))
      (if cut-short (journal-cut-short tx wake) tx)
      (if (= "ran" outcome) (settle-memos tx wake said) tx)
      (tell-refusals tx wake report)
      (tell-shown tx wake shown)
      ;; Only a cost can move the week's total.
      (if (wake-cost cost-usd) (warn-of-spend tx) tx)
      (dissoc tx :said-labels))))

;; the operator's own

(defn- operator-only! [{:keys [actor]} what]
  (when-not (= operator actor)
    (reject! :forbidden (str "Only the operator " what "."))))

(defmethod decide* :result/refused [{:keys [state actor] :as tx} {{:keys [tool]} :args}]
  ;; relay kept a tool's result from a public role's session for carrying
  ;; private. The role's own call reports it; the operator is told which
  ;; tool, never what it returned.
  (caller-role! tx)
  (when-not (public-actor? tx) (reject! :forbidden "Only a public role's results are refused."))
  (tell tx "result-refused" "alert" "low" "Something private was kept off the web"
        [(str tool " returned your private things during web work, so it was held back.")]
        :role actor :labels (id-labels state actor)))

(def setup-problems
  "What relay tells the operator when a tool fails because something on
  this machine is not set up, by the problem's name: a subject and the
  paragraphs, plain, with the one thing to do."
  {"search-key"
   {:subject "Web search isn't set up yet"
    :status (str "Web search isn't set up yet. Store the Brave Search key with:\n"
                 "  security add-generic-password -a \"$USER\" -s relay-brave -w")
    :items ["There's no Brave Search key where relay looks for it, so nothing can be looked up on the web."
            (str "If you keep it in the login keychain, as relay init suggests, add it with:\n\n"
                 "    security add-generic-password -a \"$USER\" -s relay-brave -w\n\n"
                 "It is used only to send searches to Brave. Get one at https://brave.com/search/api/."
                 " Searches work as soon as it is there.")]
    :still "Web search still isn't set up"
    :fix (str "Store the Brave Search key with\n\n"
              "    security add-generic-password -a \"$USER\" -s relay-brave -w")}})

(defn- unmet-requests
  "The operator's own requests that wake `wake` carried and a setup
  problem stopped, not yet told: their memo ids and subjects."
  [state wake]
  (for [id (get-in state [:wakes wake :memos])
        :let [m (get-in state [:memos id])]
        :when (and (= operator (:from m)) (not (get-in state [:setup-told id])))]
    {:memo id :subject (:subject m)}))

(defn- unmet-line [requests]
  (str (str/join ", " (map #(pr-str (str (:subject %))) requests))
       " couldn't be done without it, so ask again once the key is in."))

(defmethod decide* :tool/broken [{:keys [state] :as tx} {{:keys [tool problem wake]} :args}]
  ;; A tool that cannot work until the operator sets something up on this
  ;; machine. They are told once, by relay, with what to do; the role that
  ;; called it is told not to report it.
  ;; A request of the operator's own that it stopped is named, once, so
  ;; they know to ask again: nothing reruns it by itself.
  (dispatcher-only! tx)
  (let [{:keys [subject items still fix]} (or (setup-problems problem) (reject! (str "No setup problem " (pr-str problem) ".")))
        requests (vec (when (integer? wake) (unmet-requests state wake)))
        event (cond-> {:tool tool :problem problem :memos (mapv :memo requests)}
                ;; The wake it stopped, so the daily note can say a grant
                ;; search did not run.
                (integer? wake) (assoc :wake wake))]
    (cond
      (not (get-in state [:tools-broken tool]))
      (-> (emit tx "tool/broken" event)
          (tell "tool-broken" "alert" "normal" subject
                (cond-> (vec items) (seq requests) (conj (unmet-line requests))) :tool tool))
      (seq requests)
      (-> (emit tx "tool/broken" event)
          (tell "tool-broken" "alert" "normal" still [(unmet-line requests) fix] :tool tool))
      :else tx)))

(defmethod decide* :tool/working [{:keys [state] :as tx} {{:keys [tool]} :args}]
  (dispatcher-only! tx)
  (if (get-in state [:tools-broken tool])
    (emit tx "tool/working" {:tool tool})
    tx))

(defmethod evolve* "tool/broken" [state {:keys [data]}]
  (reduce #(assoc-in %1 [:setup-told %2] true)
          (cond-> (assoc-in state [:tools-broken (:tool data)] (:problem data))
            (get-in state [:wakes (:wake data)])
            (update-in [:wakes (:wake data) :tool-failures] (fnil conj #{}) (:problem data)))
          (:memos data)))

(defmethod evolve* "tool/working" [state {:keys [seq data]}]
  (-> (update state :tools-broken dissoc (:tool data))
      (resolve-alerts seq #{"tool-broken"} :tool (:tool data))))

(defmethod decide* :conversation/turn-unrecorded [{:keys [state] :as tx} {{:keys [wake]} :args}]
  ;; relay serve could not record the end of a conversation's turn, so the
  ;; role stays busy until it can; it keeps trying and asks for this once.
  (dispatcher-only! tx)
  (let [{:keys [role chat]} (get-in state [:wakes wake])]
    (if chat
      (tell tx "turn-unrecorded" "alert" "normal" "relay could not record the end of a conversation"
            ["relay keeps trying. Until it can, that conversation stays busy and nothing else starts in it."
             "A full disk, or a log relay cannot write to, would do this."]
            :role role :wake wake :labels (id-labels state role))
      tx)))

(defmethod decide* :conversation/line-dropped [{:keys [state] :as tx} {{:keys [wake size]} :args}]
  (dispatcher-only! tx)
  (let [role (get-in state [:wakes wake :role])]
    (-> tx
        (emit "conversation/line-dropped" {:wake wake :role role :size size})
        (tell "conversation-line-dropped" "alert" "low" "relay dropped part of a conversation"
              [(str "A line of " size " bytes was too long to check, so it never reached your screen.")]
              :role role :labels (id-labels state role)))))

(def ^:private session-pattern
  "An ACP session id as relay keeps it: agentloop's are UUIDs."
  #"[A-Za-z0-9._:-]{1,128}")

(defn- conversation!
  "The conversation with this id, or a refusal."
  [state wake-id]
  (let [w (get-in state [:wakes wake-id])]
    (when-not (:chat w) (reject! :not-found (str "There is no conversation " (pr-str wake-id) ".")))
    w))

(defmethod decide* :conversation/turn-start [{:keys [state] :as tx} {{:keys [wake session]} :args}]
  ;; The operator sends each turn, from whichever client.
  (operator-only! tx "starts a turn of a conversation")
  (let [{:keys [role turns] :as w} (conversation! state wake)]
    (when-not (= :running (:status w)) (reject! :invalid (str "Conversation " wake " has ended.")))
    (when (in-turn? w) (reject! :invalid (str "A turn of conversation " wake " is running already.")))
    (when-not (and (string? session) (re-matches session-pattern session))
      (reject! :invalid "A turn needs the ACP session it runs in."))
    ;; The role takes one turn at a time: this one waits for the wake, or
    ;; for a turn of another of its conversations.
    (when (working-wake state role)
      (reject! :busy (str role " is busy with scheduled work. Send this again once it is done.")
               (id-labels state role)))
    (when (some #(and (not= wake (:id %)) (in-turn? %)) (open-conversations state role))
      (reject! :busy (str role " is busy in another conversation. Send this again once it is done.")
               (id-labels state role)))
    (emit tx "conversation/turn-started" {:wake wake :role role :session session :turn (inc turns)})))

(defmethod decide* :conversation/turn-end [{:keys [state] :as tx} {{:keys [wake stop-reason]} :args}]
  ;; Total: whatever ends a turn may be told twice, or after the wake.
  (dispatcher-only! tx)
  (let [w (get-in state [:wakes wake])]
    (if (and (:chat w) (= :running (:status w)) (in-turn? w))
      (end-turn tx wake stop-reason)
      tx)))

(defmethod decide* :conversation/seen [{:keys [state] :as tx} {{:keys [wake turn]} :args}]
  (operator-only! tx "says what they have seen of a conversation")
  (let [{:keys [role turns seen]} (conversation! state wake)]
    (when-not (and (integer? turn) (<= 1 turn (or turns 0)))
      (reject! :invalid (str "Conversation " wake " has no turn " (pr-str turn) ".")))
    (if (> turn (or seen 0))
      (emit tx "conversation/seen" {:wake wake :role role :turn turn})
      tx)))

(def max-thread-name
  "The longest a conversation's name is, in code points."
  60)

(defn clean-thread-name
  "A conversation's name as relay keeps it, from the text a model made of
  its first exchange: hidden characters taken out, one line, trimmed of
  quotes and a closing full stop, cut at a word to max-thread-name. Nil
  when nothing is left. Pure."
  [s]
  (let [one (-> (text/without-hidden (str s))
                (str/replace #"\s+" " ")
                str/trim
                (str/replace #"^[\"'`*#\s]+|[\"'`*.\s]+$" ""))
        n (.codePointCount ^String one 0 (count one))]
    (cond
      (str/blank? one) nil
      (<= n max-thread-name) one
      :else (let [cut (subs one 0 (.offsetByCodePoints ^String one 0 max-thread-name))
                  at-word (str/replace cut #"\s+\S*$" "")]
              (str (if (str/blank? at-word) cut at-word) "…")))))

(defmethod decide* :thread/name [{:keys [state config] :as tx} {{:keys [wake name labels]} :args}]
  ;; relay names a conversation once, from its first exchange. The name is
  ;; text a model made of what the session said, so it carries the labels
  ;; the session had (as the harness reported them), or every label it
  ;; could have had.
  (dispatcher-only! tx)
  (let [w (conversation! state wake)
        cleaned (clean-thread-name name)]
    (cond
      (nil? cleaned) (reject! :invalid "A conversation's name needs some text.")
      (:name w) tx
      :else (emit tx "thread/named" {:wake wake :role (:role w) :name cleaned}
                  (if (and (sequential? labels) (seq labels) (every? known-label? labels))
                    (union labels)
                    (session-labels-bound state config (:role w)))))))

(defmethod decide* :thread/name-spent [{:keys [state] :as tx} {{:keys [wake outcome cost-usd usage]} :args}]
  ;; The model call that names a conversation costs money whether or not
  ;; it gave a title, so what it cost is recorded either way, against the
  ;; role, and counts in the week's spend and its budget warnings.
  (dispatcher-only! tx)
  (let [w (conversation! state wake)]
    (-> tx
        (emit "thread/naming-spent"
              (cond-> {:wake wake :role (:role w) :outcome (if (string? outcome) outcome "ran")}
                (wake-usage usage) (assoc :usage (wake-usage usage))
                (wake-cost cost-usd) (assoc :cost-usd (wake-cost cost-usd))))
        (as-> tx (if (wake-cost cost-usd) (warn-of-spend tx) tx)))))

(defmethod decide* :thread/reopen [{:keys [state] :as tx} {{:keys [wake]} :args}]
  ;; Opening a conversation that retired brings it back: its last activity
  ;; is now, so it is in the sidebar again. Nothing is rewritten.
  (operator-only! tx "reopens a thread")
  (let [w (get-in state [:wakes wake])]
    (when-not w (reject! :not-found (str "There is no thread " (pr-str wake) ".")))
    (emit tx "thread/reopened" {:wake wake :role (:role w)})))

;; flags: the operator marks a wake or a conversation to find it later

(def flag-values #{"good" "bad"})

(defmethod evolve* "wake/flagged" [state {:keys [seq at data]}]
  (update-in state [:wakes (:wake data) :flags] (fnil conj [])
             {:id seq :value (:value data) :note (:note data) :at (inst at)}))

(defmethod decide* :wake/flag [{:keys [state] :as tx} {{:keys [wake value note]} :args}]
  ;; A flag grants nothing and changes nothing a role sees, so it needs
  ;; no code; it is still the operator's alone.
  (operator-only! tx "flags a wake or a conversation")
  (when-not (and (integer? wake) (get-in state [:wakes wake]))
    (reject! :not-found (str "There is no wake or conversation " wake ".")))
  (when-not (flag-values value)
    (reject! :invalid (str "A flag is good or bad, not " (pr-str value) ".")))
  (emit tx "wake/flagged" (cond-> {:wake wake :value value}
                            (not (blank? note)) (assoc :note (str/trim note)))))

;; The operator calls a link safe, or takes that back. A live link is
;; left whole wherever relay shows it, whoever wrote the text around it
;; (relay.text/for-operator). So only two things make one: the operator,
;; here, and a scout's memo, for the links the web showed it (memo/send).
;; The operator gives the address, whole or as relay shows a broken one.

(defn- link-arg
  "The address the operator named: mended when it is in its broken form
  (relay.text/mend), and without the marks that close a clause after it.
  A refusal when it is not one http or https address in plain ASCII."
  [url]
  (let [s (if (string? url) (text/mend url) "")
        [before link] (when-not (re-find #"\s" s) (text/address-in s))]
    (when-not (and link (= "" before))
      (reject! :invalid (str "A link is one http or https address of letters, digits and - . _ ~ / ? # & = % : + @,"
                             " ending in a letter, a digit or a slash, with no user name before its host."
                             " Write a host in other letters in its xn-- form.")))
    link))

(defmethod decide* :link/keep [{:keys [state] :as tx} {{:keys [url]} :args}]
  (operator-only! tx "keeps a link live")
  (let [link (link-arg url)]
    (if (contains? (live-links state) link)
      tx
      (emit tx "link/kept" {:link link}))))

(defmethod decide* :link/drop [{:keys [state] :as tx} {{:keys [url]} :args}]
  (operator-only! tx "drops a link")
  (let [link (link-arg url)]
    (if (contains? (get-in state [:links :dropped]) link)
      tx
      (emit tx "link/dropped" {:link link}))))

;; relay connect: the operator looked at a remote server's tools and
;; pinned the definition of each one relay proposed. Every later session,
;; of any role, is held to it, so connecting again replaces what an
;; earlier connect or first use pinned.
(defmethod decide* :tools/pin [{:keys [state] :as tx} {{:keys [pins]} :args}]
  (operator-only! tx "pins tool definitions")
  (when-not (and (map? pins) (seq pins)
                 (every? (fn [[t d]] (and (string? t) (re-matches #"[A-Za-z0-9_-]{1,64}" t)
                                          (string? d) (re-matches #"[0-9a-f]{64}" d)))
                         pins))
    (reject! :invalid "Pins are tool names and SHA-256 digests in lowercase hex."))
  (reduce (fn [tx [tool digest]]
            (if (= digest (tool-pin state tool)) tx (emit tx "tool/pinned" {:tool tool :digest digest})))
          tx (sort-by key pins)))

(defmethod decide* :wake/end [{:keys [state] :as tx} {{:keys [wake] :as args} :args}]
  (dispatcher-only! tx)
  (when-not (= :running (get-in state [:wakes wake :status]))
    (reject! :invalid (str "Wake " wake " is not running.")))
  (end-wake tx wake args))

;; the tick

(defn- fire-routine
  "Sends a routine's run: its instructions as a memo to its owner, as the
  tick does when it comes due."
  [tx {:keys [owner name instructions schedule] :as r}]
  (let [;; A run copies the routine, so it is public when the
        ;; routine is.
        tx (with-public tx (:public r)
             #(send-memo % {:from dispatcher :to owner :subject name :body instructions
                            :routine name}
                         (:labels r)
                         ;; What shaped the routine when it was written,
                         ;; not all its writer had in context.
                         (sources-of (:state tx) (:version r) (:labels r))))
        memo-id (:seq (first (filter #(= "memo/sent" (:type %))
                                     (rseq (:events tx)))))]
    (emit tx "routine/fired" {:owner owner :name name :memo memo-id
                              :one-off (schedule/one-off? (schedule/parse schedule))})))

(defn- fire-routines [{:keys [state config now] :as tx}]
  (reduce (fn [tx r]
            (if (routine-due? (:state tx) config r now)
              (fire-routine tx r)
              tx))
          tx
          (mapcat #(active-routines state %) (active-role-ids state))))

(defn find-routine
  "The active routine `name` of `owner`, or, with no owner, the one active
  routine of that name, whoever owns it: {:routine r} or {:problem text}."
  [state owner name]
  (let [named (for [id (active-role-ids state)
                    r (active-routines state id)
                    :when (and (= name (:name r)) (or (nil? owner) (= owner id)))]
                r)]
    (cond
      (empty? named) {:problem (str "There is no routine called " name (when owner (str " for " owner))
                                    ". relay routines lists them.")}
      (next named) {:problem (str (count named) " roles have a routine called " name ": "
                                  (str/join ", " (sort (map :owner named)))
                                  ". Say which, as relay routine run <role> " name ".")}
      :else {:routine (first named)})))

(defmethod decide* :routine/run [{:keys [state] :as tx} {{:keys [owner name]} :args}]
  ;; The operator runs a routine now, to see what it does: its run goes out
  ;; exactly as the tick sends it, and its schedule counts from now.
  (operator-only! tx "runs a routine by hand")
  (let [{:keys [routine problem]} (find-routine state owner name)]
    (when problem (reject! :not-found problem))
    (when (has-open-run? state routine)
      (reject! :conflict (str "The last run of " name " (memo " (:last-memo routine) ") is still open, so "
                              (:owner routine) " has it already.")))
    (fire-routine tx routine)))

(defn- trip-guards [{:keys [state config ^Instant now] :as tx}]
  (reduce (fn [tx id]
            (let [reported (get-in (:state tx) [:guards id])
                  window (Duration/ofMinutes (:runaway-window-minutes config))]
              (if (and (seq (waiting-memos state config id now))
                       (not (busy? state id))
                       (running-away? state id config now)
                       (or (nil? reported) (not (after? (.plus ^Instant reported window) now))))
                (tell tx "runaway-guard-tripped" "alert" "high" "relay paused work that kept restarting"
                      [(str "It started more often in the last " (:runaway-window-minutes config)
                            " minutes than ordinary use explains. The work is waiting and nothing was dropped;"
                            " relay status shows where.")]
                      :role id :labels (id-labels state id))
                tx)))
          tx (active-role-ids state)))

(defn- report-unwakeable
  "Tells the operator, once for each reason, about a public role that cannot
  run as one, and how to fix it."
  [{:keys [state config] :as tx}]
  (reduce (fn [tx id]
            (let [why (unwakeable-reason (:state tx) config id)
                  told (get-in (:state tx) [:unwakeable-told id])]
              (cond
                (and why (not= why told))
                (tell tx "public-role-cannot-run" "alert" "normal" (str "Web work by " id " is stopped")
                      [(str "It waits until this is put right: " why)]
                      :role id :reason why :labels (id-labels state id))
                ;; Put right, so a later breakage is told again.
                (and told (not why))
                (tell tx "public-role-can-run" "note" "low" (str "Web work by " id " runs again")
                      ["It carries on as usual from now on."] :role id :labels (id-labels state id))
                :else tx)))
          tx (active-role-ids state)))

(defn- report-misnamed-roles
  "Tells the operator, once for each change, when relay.edn names the
  steward by an id no active role has (config/role-name-problems), and
  resolves the alert when the names are put right."
  [{:keys [state config] :as tx}]
  (let [problems (vec (config/role-name-problems config (active-role-ids state)))]
    (if (= problems (vec (:misnamed-told state)))
      tx
      (cond-> (emit tx "settings/misnamed" {:problems problems})
        (seq problems)
        (tell "settings-misnamed" "alert" "normal" "relay.edn names a role that isn't there"
              (conj problems "Until it is set, relay works as if that role were missing."))))))

(defmethod evolve* "settings/misnamed" [state {n :seq data :data}]
  (let [problems (vec (:problems data))]
    (-> (resolve-alerts state n #{"settings-misnamed"} :origin "settings-misnamed")
        (cond-> (empty? problems) (dissoc :misnamed-told)
                (not-empty problems) (assoc :misnamed-told problems)))))

(defn- report-outages [{:keys [state config ^Instant now] :as tx}]
  (reduce (fn [tx [harness h]]
            (if (and (= "unreachable" (:condition h))
                     (not (:operator-told h))
                     (:down-since h)
                     (not (after? (.plus ^Instant (:down-since h)
                                         (Duration/ofMinutes (:outage-patience-minutes config)))
                                  now)))
              (tell tx "harness-unreachable" "alert" "high"
                    (str "The model service has been unreachable since " (:down-since h))
                    ["Work waits, and nothing has been dropped. It carries on by itself once the service is back."]
                    :harness harness)
              tx))
          tx (sort-by key (:harnesses state))))

(def conversation-gone
  "What a conversation the tick found lost says: its client stopped relay
  before relay could record the end."
  "The conversation's client went away without letting relay record the end.")

(defmethod decide* :tick [tx {{:keys [lost-wakes]} :args}]
  (dispatcher-only! tx)
  (as-> tx tx
    ;; A wake whose runner process is gone ended without saying how. It
    ;; counts against its memos, like a crash, so a memo that kills its
    ;; runner every time is still dead-lettered in the end. A conversation
    ;; carries no memos, and its process belongs to its client, which may
    ;; close it by killing it outright (Zed kills the whole process group),
    ;; so a lost one is the client going away, not a crash.
    (reduce (fn [tx id]
              (let [wake (get-in (:state tx) [:wakes id])]
                (cond
                  (not= :running (:status wake)) tx
                  (:chat wake) (end-wake tx id {:outcome "ran" :crashed false :said conversation-gone})
                  :else (end-wake tx id {:outcome "ran" :crashed true
                                         :said "The process running this wake disappeared."}))))
            tx (sort lost-wakes))
    (fire-routines tx)
    (trip-guards tx)
    (report-unwakeable tx)
    (report-misnamed-roles tx)
    (report-outages tx)))

;; messages to the operator (relay.messages)

(defn message
  "A message relay told the operator, by id, or nil."
  [state id]
  (get-in state [:messages id]))

(defn message-author
  "The role that told the operator a message, or nil when relay did: a
  role's tell_operator, or the role that sent a memo to the operator. The
  role may no longer be active."
  [state m]
  (or (:role m)
      (when-let [from (get-in state [:memos (:memo m) :from])]
        (when (get-in state [:roles from]) from))))

(defn- deliveries! [{:keys [state]} channel ids]
  (when-not (and (string? channel) (sequential? ids) (seq ids)
                 (every? #(get-in state [:messages % :deliveries channel]) ids))
    (reject! :not-found "No such delivery.")))

(defmethod decide* :message/delivered [tx {{:keys [channel messages]} :args}]
  (dispatcher-only! tx)
  (deliveries! tx channel messages)
  (emit tx "message/delivered" {:channel channel :messages (vec messages)}))

(defmethod decide* :message/failed [{:keys [state config now] :as tx} {{:keys [channel messages error final]} :args}]
  (dispatcher-only! tx)
  (deliveries! tx channel messages)
  ;; A failed delivery is tried again after a wait that doubles, a few
  ;; times; one whose channel is gone from relay.edn is not.
  (let [attempt (inc (apply max (map #(or (get-in state [:messages % :deliveries channel :attempts]) 0) messages)))]
    (emit tx "message/failed"
          {:channel channel :messages (vec messages) :error (str error) :attempt attempt
           :retry-at (when (and (not final) (< attempt messages/attempts))
                       (str (.plusSeconds ^Instant now (config/retry-delay-seconds config attempt))))})))

(defn messages-due
  "The deliveries the tick makes (relay.messages/due-now)."
  [state ^Instant now ^Instant stale-before]
  (messages/due-now (vals (:messages state)) now stale-before))

(defmethod decide* :message/send [{:keys [state actor] :as tx} {{:keys [subject sections urgency in-reply-to memo]} :args}]
  ;; tell_operator: a role tells the operator something. It gives the
  ;; content and how urgent it is; relay.edn alone says where it goes.
  (caller-role! tx)
  (when (public-actor? tx)
    (reject! :forbidden "Web work reports back by memo, not to the operator directly."))
  (let [urgency (or urgency "normal")
        parent (when (some? in-reply-to)
                 (or (message state in-reply-to) (reject! :not-found (str "There is no message " in-reply-to "."))))]
    (when-not (some #{urgency} messages/urgencies)
      (reject! (str "urgency is one of " (str/join ", " messages/urgencies) ".")))
    (when (str/includes? (str subject) "\n") (reject! "A message's subject is one line."))
    ;; The memo it is about, so relay does not tell the operator the
    ;; same again when the memo is closed or blocked.
    (when (some? memo)
      (when-not (= actor (:to (get-in state [:memos memo])))
        (reject! :invalid (str "Memo " memo " is not addressed to " actor "."))))
    (when-not (and (sequential? sections) (every? map? sections)
                   (every? #(and (sequential? (:items %)) (every? (fn [i] (or (string? i) (map? i))) (:items %))) sections))
      (reject! "A message is sections of items."))
    (let [kind (if parent "reply" "note")
          ;; Only relay numbers what the operator can act on (the daily note).
          sections (mapv (fn [sec] (update sec :items (fn [its] (mapv #(if (map? %) (dissoc % :action :link :labels) %) its)))) sections)
          draft (try (messages/message {:kind kind :urgency urgency :subject subject :sections sections
                                        :in-reply-to in-reply-to})
                     (catch clojure.lang.ExceptionInfo e (reject! (ex-message e))))]
      (apply tell tx "told" kind urgency (:subject draft) nil
             (cond-> [:sections (:sections draft) :in-reply-to in-reply-to :role actor]
               (some? memo) (conj :request memo))))))

;; ingest (relay.ingest): what came in from outside, as memos

(defn ingest-record
  "What an ingest source has brought in: {:seen {key version} :cursor
  :failing}."
  [state source]
  (get-in state [:ingest source] {:seen {}}))

(defn- reply-role
  "Who hears the operator's reply to a message: the role that told it
  (message-author) when it is still active and not public, else
  `fallback`."
  [state config m fallback]
  (let [role (message-author state m)]
    (if (and role (active-role? state role) (not (config/public? config role))) role fallback)))

(defn- email-channel-for
  "The name of the email channel whose :to is `address`."
  [config address]
  (first (sort (for [[n ch] (get-in config [:messages :channels])
                     :when (= :email (:kind ch))
                     :when (= (str/lower-case (str (:to ch))) address)]
                 n))))

;; Replies: the one path for the operator's answer to a message, whatever
;; channel brought it (mail here, the client channel in :message/reply).

(defn- answered-memo
  "Closes the memo to the operator that message `parent` came from, if it
  is still open: she has answered it, so it no longer waits for her."
  [{:keys [state actor] :as tx} parent text]
  (let [m (some->> (:memo parent) (memo state))]
    (if (and m (= operator (:to m)) (= :unread (:status m)))
      (-> (assoc tx :actor operator)
          (emit "memo/closed" {:memo (:id m) :outcome (str "Answered: " (messages/clip-subject text))})
          (assoc :actor actor))
      tx)))

(declare act-on-reply)

(defn- record-reply
  "The operator's answer to message `parent`, verified as hers by the
  channel it came through: a memo from her to `to`, the role that hears
  it, and a message/replied event on the message's thread. The memo
  quotes the message's subject, so it carries the message's labels. The
  memo she was told the message from, if any, is closed. A reply to a
  daily note that says \"revert 1\" or \"not 2\" is done in code here,
  whichever channel brought it. A reply that says nothing else
  (digest/only-acts?) goes to no role: relay has done all it asks, and
  waking a model only to say so would cost a wake and a second answer."
  [tx parent to memo channel text]
  (let [note? (= "daily-note" (:origin parent))
        tell-role? (not (and note? (digest/only-acts? text (:numbered parent))))
        ;; Her verified words have no outside source, whatever the
        ;; message she answers drew on: the labels it quotes still bound
        ;; what the memo may hold (I3), but what is done at her request is
        ;; hers, and quiet (decision 14).
        tx (if tell-role?
             (cond-> (with-public (dissoc tx :sources) false
                       #(send-memo % {:from operator :to to :subject (:subject memo) :body (:body memo)}
                                   (union (:labels memo) (:labels parent)) []))
               (contains? tx :sources) (assoc :sources (:sources tx)))
             tx)]
    (-> tx
        (emit "message/replied" (cond-> {:message (:id parent) :channel channel :text text}
                                  tell-role? (assoc :memo (last-id tx))))
        (answered-memo parent text)
        (cond-> note?
          (-> (act-on-reply parent text channel)
              (merge (select-keys tx [:actor :labels :public])))))))

(defn- record-mail*
  "A mail that is not the agent's own (record-mail)."
  [{:keys [state config] :as tx} src msg size partial]
  (let [verdict (ingest/mail-verdict msg config src)
        parent (some->> (ingest/thread-target msg (:messages state) (ingest/agent-domains config))
                        (message state))
        memo (ingest/mail-memo msg verdict parent {:partial partial :size size})
        reply? (and (:trusted verdict) parent)]
    (if reply?
      (record-reply tx parent (reply-role state config parent (:to src)) memo
                    (email-channel-for config (:from verdict)) (ingest/reply-text msg))
      (with-public tx false
        #(send-memo % {:from (:from memo) :to (:to src) :subject (:subject memo) :body (:body memo)}
                    (:labels memo))))))

(defn- record-mail
  "One mail that came in: a memo to the source's role, and when it is the
  operator's verified reply to a message relay sent, a reply on that
  message's thread too. The agent's own mail (relay.ingest/agents-own?)
  is passed over: it is marked seen and becomes nothing."
  [{:keys [config] :as tx} src {:keys [raw size partial]}]
  (let [msg (mailbox/parse (str raw))]
    (if (ingest/agents-own? msg config)
      tx
      (record-mail* tx src msg size partial))))

(defn- record-github
  "A memo for every items-per-memo of each repository's fresh items. None
  is left for later: the cursor the poll stored is past all of them, so
  an item not recorded now would never be fetched again."
  [tx src fresh]
  (reduce (fn [tx its]
            (let [{:keys [subject body labels from]}
                  (ingest/github-memo (:repo (ffirst its)) (map first (filter #(= :new (second %)) its))
                                      (map first (filter #(= :changed (second %)) its)))]
              (with-public tx false
                #(send-memo % {:from from :to (:to src) :subject subject :body body} labels))))
          tx (for [[_ its] (sort-by key (group-by (comp :repo first) fresh))
                   batch (partition-all ingest/items-per-memo its)]
               batch)))

(defn- record-calendar [{:keys [config] :as tx} source-name src fresh removed]
  (if (or (seq fresh) (seq removed))
    (let [{:keys [subject body labels from]}
          (ingest/calendar-memo source-name fresh removed (config/zone config))]
      (with-public tx false
        #(send-memo % {:from from :to (:to src) :subject subject :body body} labels)))
    tx))

(defn reminder-outside
  "Every reminder text an outside session ever asked to write, with the
  labels and sources of the write: {text {:labels :sources}}."
  [state]
  (:reminder-outside state))

(defn shown-provenance
  "What showing these reminders' words to a role carries
  (relay.eventkit/shown-provenance): private, and the labels and sources
  of any that an outside session asked to write."
  [state reminders]
  (eventkit/shown-provenance (reminder-outside state) reminders))

(defn- record-reminders [{:keys [state] :as tx} source src fresh]
  (if-let [{:keys [subject body labels from sources]} (ingest/reminders-memo source fresh #(shown-provenance state %))]
    (with-public tx false
      #(send-memo % {:from from :to (:to src) :subject subject :body body} labels (not-empty sources)))
    tx))

(defmethod decide* :ingest/record [{:keys [state config] :as tx} {{:keys [source items keys cursor]} :args}]
  ;; What an ingest source's poll found (relay.ingest-run fetched it).
  ;; Only what was never seen, or seen at another version, becomes a
  ;; memo, so two ticks that poll at once record it once.
  (dispatcher-only! tx)
  (let [src (get-in config [:ingest source])]
    (when-not src (reject! :not-found (str "relay.edn has no ingest source " source ".")))
    (active-role! state (:to src))
    (let [{:keys [seen failing] old-cursor :cursor :as old} (ingest-record state source)
          kind (:kind src)
          ;; Mail and calendar events not taken now come in the next
          ;; poll, which fetches them again. GitHub items cannot wait:
          ;; the cursor moves past every item the poll returned.
          fresh (cond->> (ingest/fresh seen items)
                  (= :pop3 kind) (take ingest/mails-per-poll)
                  (#{:ics :apple-calendar :apple-reminders} kind) (take ingest/items-per-memo)
                  true vec)
          present (set keys)
          listed (set (map :key items))
          ;; A calendar event gone from the feed was removed; one still in
          ;; it but no longer coming up is let go of quietly. At most a
          ;; memo's worth of removals at a time, the rest next poll.
          calendar? (ingest/calendar-kind? kind)
          removed (when calendar?
                    (vec (take ingest/items-per-memo (sort (filter #(not (present %)) (clojure.core/keys seen))))))
          aged (when calendar? (vec (sort (filter #(and (present %) (not (listed %))) (clojure.core/keys seen)))))
          ;; A reminder gone from its list, or done too long ago to be
          ;; read, is let go of quietly.
          vanished (when (= :apple-reminders kind) (vec (sort (filter #(not (present %)) (clojure.core/keys seen)))))
          tx (case kind
               :pop3 (reduce #(record-mail %1 src (first %2)) tx fresh)
               :github (record-github tx src fresh)
               (:ics :apple-calendar) (record-calendar tx source src fresh (mapv #(get seen %) removed))
               :apple-reminders (record-reminders tx source src fresh))
          ;; What a calendar or reminders source showed, for the tools that
          ;; read it on demand.
          snapshot (case kind
                     (:ics :apple-calendar) (mapv (comp ics-feed/event->data :event) items)
                     :apple-reminders (mapv :reminder items)
                     nil)
          new-seen (vec (for [[it _] fresh] [(:key it) (:version it)]))
          gone (vec (concat removed aged vanished))
          ;; A new issue or pull request a person opened gets a push, all
          ;; of a tick's in one (:github/announce).
          people (when (= :github kind)
                   (vec (for [[it st] fresh :when (= :new st) :when (ingest/news? src it)]
                          (select-keys it [:repo :number :kind :title :user :url]))))]
      (if (or (seq new-seen) (seq gone) (not= cursor old-cursor) failing
              (and snapshot (or (not= snapshot (:snapshot old)) (nil? (:snapshot-at old)))))
        (emit tx "ingest/polled" (cond-> {:source source :seen new-seen :gone gone :cursor cursor}
                                   (seq people) (assoc :people people)
                                   snapshot (assoc :snapshot snapshot)))
        tx))))

(defmethod decide* :ingest/failed [{:keys [state config ^Instant now] :as tx} {{:keys [source error]} :args}]
  ;; A poll that failed. Recorded when it starts failing or fails another
  ;; way, not at every poll; the operator is told once it has failed for
  ;; :outage-patience-minutes, and not again until it has worked.
  (dispatcher-only! tx)
  (when-not (get-in config [:ingest source]) (reject! :not-found (str "relay.edn has no ingest source " source ".")))
  (let [error (ingest/one-line (str error) 300)
        f (:failing (ingest-record state source))
        tx (if (and f (= error (:error f))) tx (emit tx "ingest/failed" {:source source :error error}))
        f (:failing (ingest-record (:state tx) source))
        patience (Duration/ofMinutes (:outage-patience-minutes config))]
    (if (and (not (:told f)) (not (note-collects? config))
             (not (.isBefore now (.plus ^Instant (:since f) patience))))
      (tell tx "ingest-failing" "alert" "normal" (str "Could not check " source)
            [(str "relay has not been able to check " source " since " (:since f)
                  ". The last try said: " error)
             "It keeps trying. When it works again, what came in meanwhile arrives then."]
            :source source)
      tx)))

(def reply-limit 4000)

(defmethod decide* :message/reply [{:keys [state config actor] :as tx} {{:keys [in-reply-to text]} :args}]
  ;; The operator answers a message from the client channel, which is
  ;; authenticated (the tailnet), so it is hers. It takes the same path
  ;; as her verified mail (record-reply). The entry point cleaned the
  ;; text (relay.text/sanitize-input).
  (when-not (= operator actor)
    (reject! :forbidden "Only the operator answers a message."))
  (let [m (or (message state in-reply-to) (reject! :not-found (str "There is no message " in-reply-to ".")))
        _ (when (:legacy m)
            (reject! :invalid (str "Message " in-reply-to " is from before relay's upgrade, and what it asked"
                                   " about is gone, so it cannot be answered. relay ready shows what is current.")))
        ;; relay tells the daily note itself; the role that writes its
        ;; suggestions hears the answer, and record-reply does what it
        ;; asks ("revert 1", "not 2").
        note? (= "daily-note" (:origin m))
        role (if note? (digest/role-of config) (message-author state m))
        text (require-text text "A reply")]
    (when-not role
      (reject! :invalid "That message came from relay itself, so there is nobody to answer it."))
    (when-not (if note?
                (and (active-role? state role) (not (config/public? config role)))
                (= role (reply-role state config m nil)))
      (reject! :not-found (str "The one who told you that is no longer here.")))
    (when (> (count text) reply-limit)
      (reject! :invalid (str "A reply is at most " reply-limit " characters.")))
    (record-reply tx m role (messages/reply-memo m "from relay's client" text) "client" text)))

(defmethod decide* :prepared/record [{:keys [state] :as tx} {{:keys [call tool title where preview]} :args}]
  ;; Written as the role whose session made the call, with the labels
  ;; of what that session had seen, like anything a role writes.
  (caller-role! tx)
  (when (public-actor? tx)
    (reject! :forbidden "A public role prepares nothing for the operator."))
  (when-not (and (string? call) (not (blank? call)) (string? tool) (not (blank? tool)))
    (reject! :invalid "A prepared item names the call and the tool."))
  (let [line (fn [s n] (messages/squeeze-line (let [s (str s)] (subs s 0 (min n (count s))))))
        title (line title 200)]
    (when (blank? title) (reject! :invalid "A prepared item needs a title."))
    (if (get-in state [:prepared-calls (str tool "/" call)])
      tx
      (emit tx "prepared/recorded"
            (cond-> {:call call :tool tool :title title :where (line where 400)}
              (not (blank? preview)) (assoc :preview (let [p (str/trim (str preview))] (subs p 0 (min 600 (count p))))))))))

;; the daily note (relay.digest composes it)

(defn daily-date
  "The date of the last daily note relay made, sent or not, or nil. A
  morning brief an older relay made counts as one."
  ^LocalDate [state]
  (some-> (get-in state [:daily :date]) LocalDate/parse))

(defn- acted [state message n what]
  (if (and message (get-in state [:messages message]))
    (-> state
        (update-in [:messages message :acted] (fnil assoc {}) n what)
        (assoc-in [:messages message :rev] (:next-seq state)))
    state))

(defn- touch-notes
  "Moves the rev of every daily note that numbers an item `numbers?`
  says is done now, so a client is sent each such note again: an item
  done from one note reads as done in every note that has it."
  [state numbers?]
  (reduce (fn [st [id m]]
            (if (and (= "daily-note" (:origin m)) (some numbers? (:numbered m)))
              (assoc-in st [:messages id :rev] (:next-seq state))
              st))
          state (:messages state)))

(defn- numbers-keys? [ks]
  (let [ks (set ks)] (fn [{:keys [op keys]}] (and (= "dismiss" op) (some ks keys)))))

(defmethod evolve* "brief/composed" [state {:keys [seq data]}]
  (assoc state :daily {:date (:date data) :seq seq}))

(defmethod evolve* "digest/composed" [state {:keys [seq data]}]
  ;; A note with nothing to say is not sent, and `relay note now` may make
  ;; the day's again once there is something.
  ;; The note listed the GitHub items people opened, so they are told.
  (cond-> (assoc state :daily (cond-> {:date (:date data) :seq seq :sent (not (false? (:sent data)))}
                                (contains? data :parts) (assoc :parts (vec (:parts data)))))
    (contains? data :github) (assoc :github-news [])))

(defmethod evolve* "digest/part-written" [state {:keys [seq at data labels]}]
  (assoc-in state [:daily-parts (:part data)] {:seq seq :at (inst at) :items (vec (:items data)) :labels (union labels)}))

(defmethod evolve* "suggestion/dismissed" [state {:keys [seq at data labels]}]
  (-> (reduce (fn [st k] (assoc-in st [:dismissed k] {:text (:text data) :seq seq :at (inst at) :labels (union labels)}))
              state (:keys data))
      (touch-notes (numbers-keys? (:keys data)))
      (acted (:message data) (:n data) "dismissed")))

(defmethod evolve* "offer/declined" [state {:keys [seq at data labels]}]
  (-> (reduce (fn [st k] (assoc-in st [:declined k] {:text (:text data) :offer (:offer data) :seq seq :at (inst at)
                                                      :labels (union labels)}))
              state (:keys data))
      (touch-notes (numbers-keys? (:keys data)))
      (acted (:message data) (:n data) "declined")))

(defmethod evolve* "offer/accepted" [state {:keys [data]}]
  (-> state
      (touch-notes (numbers-keys? (:keys data)))
      (acted (:message data) (:n data) "accepted")))

(defmethod evolve* "offer/outcome" [state {:keys [seq at actor data labels]}]
  (assoc-in state [:offer-outcomes (:key data)] {:key (:key data) :outcome (:outcome data) :by actor
                                                 :seq seq :at (inst at) :labels (union labels)}))

(defn- mark-undo
  "Marks the change an undo made, the event `put` (change/reverted's
  :put), :undo-of the change it undid."
  [state put undone]
  (let [cs (:recipe-changes state)
        i (dec (count cs))]
    (if (and put (>= i 0) (= put (:seq (nth cs i))))
      (assoc-in state [:recipe-changes i :undo-of] undone)
      state)))

(defmethod evolve* "change/reverted" [state {:keys [data]}]
  (-> state
      (update :reverted (fnil conj #{}) (:change data))
      (update :reminder-reverts dissoc (:change data))
      (cond-> (:lines data) (assoc-in [:reminder-outcomes (:change data)]
                                      {:lines (vec (:lines data)) :partial (boolean (:partial data))}))
      (touch-notes (fn [{:keys [op change]}] (and (= "revert" op) (= change (:change data)))))
      (mark-undo (:put data) (:change data))
      (acted (:message data) (:n data) "reverted")))

(defn note-writer-busy?
  "Whether the role that writes the daily note is still at work: running,
  or with memos open."
  [state config]
  (let [role (digest/role-of config)]
    (boolean (and role (or (working-wake state role) (seq (unread-memos state role)))))))

(defn written-parts
  "The parts written for the next note: those written since the last
  one, {part {:items :labels}}."
  [state]
  (let [since (or (get-in state [:daily :seq]) 0)]
    (into {} (for [[part p] (:daily-parts state) :when (> (:seq p) since)] [part p]))))

(defn note-redoable?
  "Whether today's note, `date`, made already, may be made again: it was
  made before its writer had gone through what is coming up (no
  \"ahead\" part), and now it has."
  [state date]
  (boolean (and (= date (daily-date state))
                (contains? (:daily state) :parts)
                (not (some #{"ahead"} (get-in state [:daily :parts])))
                (contains? (written-parts state) "ahead"))))

(def ^:private first-note-look-back
  "How far back the first daily note looks for changes to flag. Every
  later one looks back to the note before."
  (Duration/ofDays 1))

(defn note-changes
  "The recorded changes a note made at `now` looks at, and the event it
  looks back to."
  [state ^Instant now]
  (let [since (get-in state [:daily :seq])
        floor (.minus now first-note-look-back)]
    {:since (or since 0)
     :changes (cond->> (recipe-changes state)
                (nil? since) (filterv #(not (.isBefore ^Instant (inst (:at %)) floor))))}))

(defn- problem-lines
  "What relay could not check, one line a source, for the note."
  [state config]
  (let [zone (config/zone config)
        fmt (DateTimeFormatter/ofPattern "EEE d MMM HH:mm" java.util.Locale/ENGLISH)]
    (vec (for [[source {:keys [failing]}] (sort-by key (:ingest state))
               :when failing]
           (str "relay could not check " source " since "
                (.format fmt (.atZone ^Instant (:since failing) zone)) ". The last try said: " (:error failing))))))

(defn grant-search
  "What relay knows of the grant search since the event `since`
  (relay.digest/grant-search-states), from the ended wakes of the
  routine relay.edn's :daily-note :grants names: nil when it names none,
  :not-run when no wake took one of its memos, :key-failing when the
  last such wake found the web search key not working or it is still
  not set up (tool/broken), else :ran."
  [state config since]
  (when-let [[owner name] (digest/grant-routine config)]
    (let [ran (->> (vals (:wakes state))
                   (filter #(and (= owner (:role %)) (> (:id %) (or since 0)) (not= :running (:status %))
                                 (some (fn [m] (= name (:routine (memo state m)))) (:memos %))))
                   (sort-by :id))]
      (cond
        (empty? ran) :not-run
        ;; A broken key is told once, so a later wake that met it again
        ;; records nothing: it is failing while it is still broken.
        (or (contains? (set (:tool-failures (last ran))) "search-key")
            (some #{"search-key"} (vals (:tools-broken state))))
        :key-failing
        :else :ran))))

(defn compose-note
  "The note for `date` as relay.digest composes it from the state."
  [state config date ^Instant now]
  (let [{:keys [since changes]} (note-changes state now)]
    (digest/compose {:date date :changes changes :since since :written (written-parts state)
                     :dismissed (set (keys (:dismissed state)))
                     :declined (set (keys (:declined state)))
                     :github (:github-news state)
                     :github? (boolean (some #(= :github (:kind (val %))) (:ingest config)))
                     :problems (problem-lines state config)
                     :grant-search (grant-search state config since)})))

(defmethod decide* :offer/outcome [{:keys [config actor] :as tx} {{:keys [key outcome]} :args}]
  ;; What came of an offer the note made, as its writer followed it up, so
  ;; the next look-ahead knows the work is done or where it stands.
  (caller-role! tx)
  (when-not (= actor (digest/role-of config))
    (reject! :forbidden (str actor " does not write the daily note.")))
  (when-let [why (digest/outcome-problem key outcome)] (reject! why))
  (emit tx "offer/outcome" {:key (digest/slug key) :outcome (messages/squeeze-line outcome)}))

(defmethod decide* :digest/compose [{:keys [state config now] :as tx} {{:keys [date]} :args}]
  ;; Recorded once a day under the log's lock, so two ticks cannot both
  ;; make one, and a restart makes none twice. A note with nothing to say
  ;; is recorded and not sent; it does not stop the day's being made again
  ;; by hand (relay note now) once there is something to say.
  (dispatcher-only! tx)
  (let [d (or (try (LocalDate/parse (str date)) (catch Exception _ nil))
              (reject! (str "A daily note needs its date, not " (pr-str date) ".")))]
    (when (and (when-let [made (daily-date state)]
                 (or (.isAfter made d) (and (= made d) (not (false? (get-in state [:daily :sent]))))))
               (not (note-redoable? state d)))
      (reject! :invalid (str "The daily note for " d " was already made.")))
    (let [{:keys [subject sections numbered flagged]} (compose-note state config d now)]
      (cond-> (emit tx "digest/composed" {:date (str d) :sent (some? sections) :flagged flagged
                                          :github (count (:github-news state))
                                          ;; What its writer had written, so a note made
                                          ;; before it wrote anything can be made again.
                                          :parts (vec (sort (keys (written-parts state))))})
        sections (tell "daily-note" "digest" "normal" subject nil :sections sections
                       :date (str d) :numbered numbered)))))

(defmethod decide* :digest/write-part [{:keys [state config actor] :as tx} {{:keys [part items]} :args}]
  ;; The role relay.edn names for the note writes its suggestions. What
  ;; the operator turned down is dropped here, so it never comes back.
  (caller-role! tx)
  (when-not (= actor (digest/role-of config))
    (reject! :forbidden (str actor " does not write the daily note.")))
  (when-let [why (digest/part-problem part items)] (reject! why))
  (let [items (digest/clean-items items)
        kept (if (digest/dismissable part)
               (vec (remove #(digest/dismissed? (:dismissed state) part %) items))
               items)]
    (emit tx "digest/part-written" {:part part :items kept})))

(defn- note-message! [state id]
  (let [m (message state id)]
    (when-not (and m (= "daily-note" (:origin m)))
      (reject! :not-found (str "There is no daily note " id ".")))
    m))

(defn latest-note
  "The newest daily note that was sent, or nil."
  [state]
  (last (sort-by :id (filter #(= "daily-note" (:origin %)) (vals (:messages state))))))

(defn- numbered! [m n]
  (or (first (filter #(= n (:n %)) (:numbered m)))
      (reject! :not-found (str "The daily note has no item " n "."))))

(defn- restore-doc [{:keys [state] :as tx} path version]
  (let [prev (when version (doc-version state path {:version version}))
        cur (doc-version state path {})]
    (cond
      (and prev (not (:removed prev)))
      (if (and (not (:removed cur))
               (= ((juxt :content :labels #(true? (:public %))) prev) ((juxt :content :labels #(true? (:public %))) cur)))
        tx
        (emit (assoc tx :public (true? (:public prev))) "doc/put" {:path path :content (:content prev)} (:labels prev)))
      (and cur (not (:removed cur))) (emit tx "doc/removed" {:path path})
      :else tx)))

(defn- undo-target
  "The change whose :before an undo of `c` puts back. That is `c`
  itself, unless the version `c` replaced was made by a change the
  operator has undone too; then it is that change's, and so on back. So
  undoing several changes to one thing ends at the version before all
  of them, whatever order they are undone in, and never at text one of
  them wrote."
  [state c]
  (loop [c c seen #{}]
    (let [p (some->> (:prior c) (recipe-change-by-seq state))]
      (if (and p (contains? (:reverted state) (:seq p)) (not (seen (:seq p))))
        (recur p (conj seen (:seq p)))
        c))))

(defn- revert-change
  "Puts back what change `c` replaced, as the operator: the version
  before it, or nothing when it made something new (undo-target says
  which earlier change's version, when that one was undone too). What is
  put back carries the labels of the text it restores."
  [{:keys [state] :as tx} c]
  (let [c (undo-target state c)
        {:keys [what owner name before change]} c
        live! #(when-not (active-role? state owner)
                 (reject! :not-found (str "The role " owner " is gone, so there is nothing to put back.")))]
    (case what
      "skill" (restore-doc tx (:path c) (:version before))
      "routine" (do (live!)
                    (let [cur (routine state owner name)]
                      (cond
                        before (emit (assoc tx :public (true? (:public before))) "routine/written"
                                     {:owner owner :name name :schedule (:schedule before)
                                      :instructions (:instructions before)}
                                     (:labels before))
                        (= :active (:status cur)) (emit tx "routine/removed" {:owner owner :name name})
                        :else tx)))
      "note" (do (live!)
                 (let [cur (get-in state [:notes owner name])]
                   (cond
                     before (emit (assoc tx :public (true? (:public before))) "note/written"
                                  {:owner owner :name name :text (:text before)} (:labels before))
                     cur (emit tx "note/removed" {:owner owner :name name})
                     :else tx)))
      ;; Adding or removing a role is never undone (digest/revert-refusal):
      ;; a removed role's name is never used again, so an undo that
      ;; took one away could not itself be undone.
      "role" (if-let [why (digest/revert-refusal c)]
               (reject! :invalid why)
               (do (live!)
                   (emit (assoc tx :public (true? (:public before))) "role/updated"
                         (assoc (select-keys before [:title :instructions :reports-to :harness :model]) :id owner)
                         (:labels before)))))))

(defn- ask-reminder-revert
  "Asks for the undo of a change to a reminder. Putting it back means
  calling the EventKit binary, which a decision cannot do, so this only
  records the request (reminders/revert-asked); relay.reminders carries
  it out and settles it (:reminders/revert-done, :reminders/revert-refuse),
  and only then is the change undone."
  [{:keys [state] :as tx} c {:keys [message n]}]
  (when (get-in state [:reminder-reverts (:seq c)])
    (reject! :invalid "relay is putting that reminder back already; it says if it cannot."))
  (-> (assoc tx :actor operator :labels [] :public false)
      (emit "reminders/revert-asked" (cond-> {:change (:seq c)} message (assoc :message message :n n)))
      (assoc :actor (:actor tx) :labels (:labels tx) :public (:public tx))))

(defn- revert!
  "Undoes change `change-seq` as the operator, or refuses with a plain
  reason: a change that cannot be undone (digest/revert-refusal), or one
  undone already. Every undo revert-change does leaves the thing as it
  was before the change, so what relay then says it did is so; one that
  emits nothing found it that way already."
  [{:keys [state] :as tx} change-seq {:keys [message n]}]
  (let [c (or (recipe-change-by-seq state change-seq)
              (reject! :not-found "There is no such change to undo."))]
    (when (contains? (:reverted state) change-seq)
      (reject! :invalid "That change was undone already."))
    (when-let [why (digest/revert-refusal c)] (reject! :invalid why))
    (if (= "reminder" (:what c))
      (ask-reminder-revert tx c {:message message :n n})
      (let [tx' (revert-change (assoc tx :actor operator :labels [] :public false) c)
          ;; What it put back, when it put back anything, so the change
          ;; that made is known as an undo (mark-undo).
          put (when (> (count (:events tx')) (count (:events tx))) (last-id tx'))]
      (-> tx'
          (emit "change/reverted" (cond-> {:change change-seq}
                                    put (assoc :put put)
                                    message (assoc :message message :n n)))
          (assoc :actor (:actor tx) :labels (:labels tx) :public (:public tx)))))))

(defn- dismiss! [tx m {:keys [n keys text labels]}]
  (-> tx
      (assoc :actor operator :labels [] :public false)
      ;; It keeps the suggestion's text, and so its labels.
      (emit "suggestion/dismissed" {:keys (vec keys) :text text :message (:id m) :n n} labels)
      (assoc :actor (:actor tx) :labels (:labels tx) :public (:public tx))))

(defn- decline! [tx m {:keys [n keys text offer labels]}]
  (-> tx
      (assoc :actor operator :labels [] :public false)
      (emit "offer/declined" {:keys (vec keys) :text text :offer offer :message (:id m) :n n} labels)
      (assoc :actor (:actor tx) :labels (:labels tx) :public (:public tx))))

(defn- accept!
  "Says yes to the offer of item `entry` of note `m` for the operator: the
  role that writes the note gets a memo from them asking it to do what it
  offered, which wakes it. The memo quotes the item, so it carries the
  item's labels; what is done at her request is hers (no sources)."
  [{:keys [state config] :as tx} m {:keys [n keys text offer labels]}]
  (let [role (digest/role-of config)]
    (when-not (and role (active-role? state role) (not (config/public? config role)))
      (reject! :not-found "Nobody writes the daily note now, so nobody can take that up."))
    (let [tx' (-> tx
                  (assoc :actor operator :labels [] :public false)
                  (emit "offer/accepted" {:keys (vec keys) :text text :offer offer :message (:id m) :n n} labels)
                  (dissoc :sources)
                  (with-public false
                    #(send-memo % {:from operator :to role
                                   :subject (messages/clip-subject (str "Yes: " (messages/squeeze-line offer)))
                                   :body (str "The operator said yes to the offer in item " n " of the daily note:\n\n"
                                              text "\n" offer "\n\n"
                                              "Do it now. Then record where it stands with offer_outcome"
                                              (when (seq keys) (str " under the key " (first keys)))
                                              ", and close this memo with what you did.")}
                                labels [])))]
      (cond-> (assoc tx' :actor (:actor tx) :labels (:labels tx) :public (:public tx))
        (contains? tx :sources) (assoc :sources (:sources tx))
        (not (contains? tx :sources)) (dissoc :sources)))))

(defn item-done
  "What has been done with numbered item `entry` of daily note `m`, from
  any note or command: \"reverted\" once its change was undone,
  \"dismissed\" once it, or the same suggestion in another note, was
  dropped, \"declined\" once its offer was turned down, \"accepted\"
  once it was taken up; else nil."
  [state m {:keys [n op change keys offer]}]
  (let [here (get-in m [:acted n])]
    (cond
      (#{"reverted" "dismissed"} here) here
      (and (= "revert" op) (contains? (or (:reverted state) #{}) change)) "reverted"
      (and (= "dismiss" op) (some #(contains? (:dismissed state) %) keys)) "dismissed"
      here here
      (and (= "dismiss" op) offer (some #(contains? (:declined state) %) keys)) "declined")))

(defn note-acted
  "What has been done with each numbered item of daily note `m`, from any
  note or command: {n done} (item-done)."
  [state m]
  (into (or (:acted m) {}) (for [e (:numbered m) :let [d (item-done state m e)] :when d] [(:n e) d])))

(def done-words
  "How what was done with a note's item reads."
  {"reverted" "undone" "dismissed" "dropped" "declined" "turned down" "accepted" "taken up"})

(def note-ops
  "What the operator can do with an item of the daily note."
  #{"revert" "decline" "dismiss" "accept"})

(defn act-sentence
  "How the operator does `op` to item `n`, as a sentence that fits where
  they are (`via`): a command at the command line (\"cli\"), plain words
  in the client (\"client\", whose keys the client shows), else a word to
  reply with. Pure."
  [via op n]
  (let [[cmd word does to plain]
        (case op
          "revert" ["revert" "revert" "undoes it" "to undo it" "undo it"]
          "decline" ["decline" "not" "says no to its offer" "to say no to its offer" "say no to its offer"]
          "dismiss" ["dismiss" "drop" "removes it" "to remove it" "drop it"]
          "accept" ["accept" "yes" "takes up its offer" "to take up its offer" "take up its offer"])]
    (case via
      "cli" (str "relay " cmd " " n " " does ".")
      "client" (str "You can " plain ".")
      (str "Reply \"" word " " n "\" " to "."))))

(defn- act-on-note
  "Does what the operator asked of item `n` of daily note `m`: undoes its
  change (revert), takes up its offer (accept: its role is asked to do
  it), says no to its offer (decline: the item stays), or drops it for
  good (dismiss). `op`, when given, must fit what the item offers; nil
  does what it offers. Declining an item with no offer is refused and
  changes nothing: a casual no must not drop a reminder for good, so only
  drop does. A refusal names what to do in the operator's words for
  where they are (`via`, act-sentence)."
  [{:keys [state] :as tx} m n op via]
  (let [{item-op :op :as item} (numbered! m n)
        op (or op item-op)
        say #(act-sentence via % n)
        ;; The item named as the note reads it, quoted, with no refs.
        change (when (= "revert" item-op) (recipe-change-by-seq state (:change item)))
        named (if (= "revert" item-op)
                (str "Item " n (when change (str ", a change to the " (digest/thing change) ",")))
                (str "Item " n ", " (digest/quoted (:text item) (:labels item)) ","))
        done (item-done state m item)]
    ;; Asking to undo what is no change says so first: whatever was done
    ;; with it, there is nothing to undo.
    (when (and (= "dismiss" item-op) (= "revert" op))
      (reject! :invalid (str named " is " (digest/item-noun (:part item)) ", not a change."
                             (when-not done
                               (str " " (when (:offer item) (str (say "decline") " ")) (say "dismiss"))))))
    (when (and done (not (and (#{"declined" "accepted"} done) (= "dismiss" op))))
      (reject! :invalid (str named " was " (done-words done) " already.")))
    (cond
      (and (= "revert" item-op) (not= "revert" op))
      (reject! :invalid (str "Item " n " is a change" (when change (str " to the " (digest/thing change))) ". "
                             (say "revert")))
      (and (= "decline" op) (nil? (:offer item)))
      (reject! :invalid (str named " has no offer to turn down. " (say "dismiss")))
      (and (= "accept" op) (nil? (:offer item)))
      (reject! :invalid (str named " has no offer to take up.")))
    (case op
      "revert" (revert! tx (:change item) {:message (:id m) :n n})
      "accept" (accept! tx m item)
      "decline" (decline! tx m item)
      "dismiss" (dismiss! tx m item))))

(defn- operator-act! [{:keys [actor]}]
  (when-not (= operator actor)
    (reject! :forbidden "Only the operator undoes a change or drops a suggestion.")))

(defmethod decide* :change/revert [{:keys [state] :as tx} {{:keys [change]} :args}]
  ;; The undo itself, by the change's own number, which the operator is
  ;; never shown: the command line resolves a handle from relay changes
  ;; (digest/revert-target) to it, and a note's number goes through
  ;; :digest/act.
  (operator-act! tx)
  (when-not (integer? change) (reject! "Name the change to undo by its number."))
  ;; Undone from the note it was flagged in, when it was, so the note
  ;; shows it done.
  (let [m (latest-note state)
        item (first (filter #(and (= "revert" (:op %)) (= change (:change %))) (:numbered m)))]
    (revert! tx change (when item {:message (:id m) :n (:n item)}))))

(defmethod decide* :digest/act [{:keys [state] :as tx} {{:keys [message n op via]} :args}]
  ;; The operator acts on a numbered item of a daily note: from the
  ;; client, the command line (via says which), or a reply.
  (operator-act! tx)
  (when-not (integer? n) (reject! "Name the item by its number in the note."))
  (when-not (or (nil? op) (note-ops op)) (reject! "op is revert, accept, decline or dismiss."))
  (let [m (if (some? message)
            (note-message! state message)
            (or (latest-note state) (reject! :not-found "There is no daily note yet.")))]
    (act-on-note tx m n op (#{"cli" "client"} via))))

(defn acted-line
  "What relay did with item `n` of daily note `m`, in plain words: the
  undo, the no to its offer or the drop it made (digest/undone-line,
  declined-line, dropped-line), read from `state`, the state after it."
  [state m n & [config]]
  (let [{:keys [op change text offer labels part]} (first (filter #(= n (:n %)) (:numbered m)))
        done (get-in state [:messages (:id m) :acted n])]
    (cond
      (and (= "revert" op) (contains? (:reminder-reverts state) change))
      (digest/asked-line (recipe-change-by-seq state change))
      ;; A reminder's undo says what it did, field by field, as the log recorded it.
      (and (= "revert" op) (get-in state [:reminder-outcomes change]))
      (str/join " " (get-in state [:reminder-outcomes change :lines]))
      (= "revert" op) (digest/undone-line (recipe-change-by-seq state change))
      (= "declined" done) (digest/declined-line text offer labels)
      (= "accepted" done) (digest/accepted-line text offer labels (or (digest/role-of config) "the steward"))
      :else (digest/dropped-line text labels part))))

(defn- act-on-reply
  "Acts on what the operator's reply to a daily note asks for (relay.
  digest/reply-acts), each on its own: one that cannot be done says why
  and stops no other. Then tells the operator once, in the thread, what
  was done, on the channel the reply came through and no other: a reply
  in the client is answered in the client alone, and nothing is pushed.
  The note itself shows each item done, so when everything asked was
  done the answer is history (resolved), not a new item in Ready; one
  that refused something stays there. :refused counts the refusals."
  [tx m text channel]
  (let [acts (digest/reply-acts text (:numbered m))]
    (if (empty? acts)
      tx
      (let [[tx lines refused] (reduce (fn [[tx lines refused] {:keys [op n]}]
                                         (try (let [tx (act-on-note (assoc tx :actor operator :labels [] :public false) m n op nil)]
                                                [tx (conj lines (str n ": " (acted-line (:state tx) m n (:config tx)))) refused])
                                              (catch clojure.lang.ExceptionInfo e
                                                (if (rejection e)
                                                  ;; A refusal names the item itself.
                                                  [tx (conj lines (ex-message e)) (inc refused)]
                                                  (throw e)))))
                                       [tx [] 0] acts)
            ;; The lines name the items, so they carry the items' labels.
            labels (union (mapcat :labels (filter #(some #{(:n %)} (map :n acts)) (:numbered m)))
                          (:labels m))]
        (tell (assoc tx :actor dispatcher :labels [] :public false)
              "daily-note-acted" "reply" "normal" (str "Re: " (:subject m)) lines :in-reply-to (:id m)
              :only-channel channel :labels labels :refused refused
              :resolved (when (zero? refused) true))))))

;; GitHub items from people, one push a tick

(defmethod decide* :github/announce [{:keys [state config] :as tx} _]
  ;; With a daily note, new items wait for it: nothing about them is
  ;; urgent. Without one they go out, all of a tick's in one message.
  (dispatcher-only! tx)
  (let [news (:github-news state)]
    (if (or (empty? news) (note-collects? config))
      tx
      (let [one (when-not (next news) (first news))]
        (-> tx
            (tell "github-news" "note" "low"
                  (if one (str "New " (:kind one) " in " (:repo one)) (str (count news) " new on GitHub"))
                  nil :sections (digest/github-sections news))
            (emit "github/announced" {:count (count news)}))))))

;; knowledge

(defn world-time
  "A time in the world, as an Instant: an ISO instant, or a date, or a date
  and time, in the operator's zone. Nil for nothing."
  ^Instant [config s what]
  (when-not (blank? s)
    (let [s (str/trim s)
          zone (config/zone config)
          attempt (fn [f] (try (f) (catch Exception _ nil)))]
      (or (attempt #(Instant/parse s))
          (attempt #(.toInstant (.atZone (LocalDateTime/parse (str/replace s " " "T")) zone)))
          (attempt #(.toInstant (.atStartOfDay (LocalDate/parse s) zone)))
          (reject! :invalid (str what " is not a time relay understands: " (pr-str s) ". Use 2026-10-14, "
                        "2026-10-14 09:00 or 2026-10-14T13:00:00Z."))))))

(def ^:private topic-pattern #"[a-z0-9][a-z0-9-]*(/[a-z0-9][a-z0-9-]*)*")

(defn- fact-topic [topic]
  (when-not (blank? topic)
    (let [t (str/trim topic)]
      (when-not (and (<= (count t) 100) (re-matches topic-pattern t))
        (reject! :invalid (str "A topic is lower case words joined by hyphens, with / between levels,"
                      " such as household/car. " (pr-str t) " is not one.")))
      t)))

(defn- fact-text [s]
  (let [t (require-text s "A fact")]
    (when (> (count t) 2000) (reject! "A fact is at most 2000 characters. Put longer content in a doc."))
    t))

(defn- validity!
  "Checks a fact's validity and returns it as strings for an event."
  [from to]
  (when (and from to (not (after? to from)))
    (reject! "A fact's valid-to must come after its valid-from."))
  {:valid-from (some-> from str) :valid-to (some-> to str)})

(defn- core-fact! [state id]
  (or (fact state id) (reject! :not-found (str "There is no fact " id "."))))

(defn- known-fact!
  "A fact's current version. For a public role, a fact whose current version
  it cannot be shown does not exist."
  [{:keys [state] :as tx} id]
  (let [f (fact state id)]
    (when (or (nil? f) (and (public-actor? tx) (not (fact-shown-to-public? state (fact-as-known f nil)))))
      (reject! :not-found (str "There is no fact " id ".")))
    (let [v (fact-as-known f nil)]
      (when (:retracted v) (reject! :invalid (str "Fact " id " was retracted.")))
      v)))

(defmethod decide* :fact/add [{:keys [config] :as tx} {{:keys [topic text valid-from valid-to]} :args}]
  (emit tx "fact/added" (merge {:topic (fact-topic topic) :text (fact-text text)}
                               (validity! (world-time config valid-from "valid-from")
                                          (world-time config valid-to "valid-to")))))

(defmethod decide* :fact/supersede [{:keys [config now] :as tx}
                                    {{:keys [fact topic text valid-from valid-to]} :args}]
  (let [old (known-fact! tx fact)
        tx (copying! tx old (str "Superseding fact " fact))
        from (or (world-time config valid-from "valid-from") now)]
    (when-let [by (:superseded-by old)]
      (reject! :conflict (str "Fact " fact " was already superseded by fact " by "; supersede that one.")))
    (when (and (:valid-from old) (not (after? from (:valid-from old))))
      (reject! :invalid (str "The change must come after fact " fact " began to hold, at " (:valid-from old)
                             ". If the fact was wrong from the start, correct it instead.")
               (item-labels old)))
    (when (and (:valid-to old) (after? from (:valid-to old)))
      (reject! :invalid (str "Fact " fact " had already stopped holding at " (:valid-to old)
                             "; add a new fact instead.")
               (item-labels old)))
    (emit tx "fact/superseded"
          (merge {:fact fact
                  :topic (if (blank? topic) (:topic old) (fact-topic topic))
                  :text (fact-text text)}
                 (validity! from (world-time config valid-to "valid-to")))
          ;; The old version's text is carried into the version that ends
          ;; it, and its topic into the new fact when none is given.
          (:labels old))))

(defn- bound
  "A validity bound for a correction: unchanged when not given, open for
  \"open\", and otherwise the time given."
  [config given current what]
  (cond (blank? given) current
        (= "open" (str/trim given)) nil
        :else (world-time config given what)))

(defn- reopen-superseded
  "When a fact that superseded another is retracted, the change never
  happened, so the fact it replaced is put back as it was before."
  [{:keys [state] :as tx} retracted-id old-id]
  (let [versions (get-in state [:facts old-id :versions])
        current (peek versions)
        before (last (take-while #(not= retracted-id (:superseded-by %)) versions))]
    (if (and before (= retracted-id (:superseded-by current)))
      ;; It puts back the old fact's own text, public only if that was.
      (with-public tx (and (:public tx) (:public current)) #(emit % "fact/corrected"
            (merge (select-keys current [:topic :text])
                   {:fact old-id :superseded-by nil
                    :valid-from (some-> (:valid-from current) str)
                    :valid-to (some-> (:valid-to before) str)
                    :why (str "Fact " retracted-id ", which superseded it, was retracted.")})
            (:labels current)))
      tx)))

(defmethod decide* :fact/correct [{:keys [config] :as tx}
                                  {{:keys [fact topic text valid-from valid-to retract why]} :args}]
  (let [cur (known-fact! tx fact)
        tx (copying! tx cur (str "Correcting fact " fact))
        why (require-text why "Saying why the record was wrong")]
    (when (and retract (:supersedes cur) (:superseded-by cur))
      ;; In the middle of a chain of changes, putting back the fact it
      ;; replaced would leave that fact and its successor's both holding.
      (reject! (str "Fact " fact " replaced fact " (:supersedes cur) " and was itself superseded by fact "
                    (:superseded-by cur) ", so retracting it would leave two facts holding at once."
                    " Correct the facts' text or times instead.")))
    (if retract
      (as-> tx tx
        (emit tx "fact/corrected" (merge (select-keys cur [:topic :text])
                                         {:fact fact :retracted true :why why
                                          :superseded-by (:superseded-by cur)}
                                         (validity! (:valid-from cur) (:valid-to cur)))
              (:labels cur))
        (if-let [old (:supersedes cur)] (reopen-superseded tx fact old) tx))
      (let [corrected (merge {:topic (if (blank? topic) (:topic cur) (fact-topic topic))
                              :text (if (blank? text) (:text cur) (fact-text text))}
                             (validity! (bound config valid-from (:valid-from cur) "valid-from")
                                        (bound config valid-to (:valid-to cur) "valid-to")))]
        (when (= corrected (merge (select-keys cur [:topic :text])
                                  (validity! (:valid-from cur) (:valid-to cur))))
          (reject! :invalid "That correction changes nothing." (item-labels cur)))
        ;; A correction keeps whatever it does not change (the times, the
        ;; topic, the text, the link to its successor), so it carries the
        ;; labels of the version it corrects.
        (emit tx "fact/corrected" (assoc corrected :fact fact :why why
                                         :superseded-by (:superseded-by cur))
              (:labels cur))))))

(defmethod decide* :fact/revert [{:keys [state] :as tx} {{:keys [fact version]} :args}]
  ;; The operator puts back a version they have read, after a change they
  ;; do not want, such as a contaminated session's. The restored version
  ;; carries the labels of the text it restores.
  (operator-only! tx "reverts a fact")
  (let [f (core-fact! state fact)
        v (first (filter #(= version (:seq %)) (:versions f)))]
    (when-not v (reject! :not-found (str "Fact " fact " has no version " version ".")))
    ;; The restored version is public when the one it restores was.
    (emit (assoc (copying! tx v (str "Version " version " of fact " fact)) :public (true? (:public v)))
          "fact/corrected"
          (cond-> (merge (select-keys v [:topic :text])
                         {:fact fact :why (str "The operator reverted it to version " version ".")
                          :superseded-by (:superseded-by v)}
                         (validity! (:valid-from v) (:valid-to v)))
            (:retracted v) (assoc :retracted true))
          (:labels v))))

(defmethod decide* :doc/revert [{:keys [state] :as tx} {{:keys [path version]} :args}]
  (operator-only! tx "reverts a doc")
  (let [v (doc-version state path {:version version})]
    (when-not v (reject! :not-found (str "There is no version " version " of " path ".")))
    (let [tx (assoc (copying! tx v (str "Version " version " of " path)) :public (true? (:public v)))]
      (if (:removed v)
        (emit tx "doc/removed" {:path path} (:labels v))
        (emit tx "doc/put" {:path path :content (:content v)} (:labels v))))))

;; calendar

(defn- calendar-writer!
  "Only a role writes the calendar. It is the agent's own; the operator's
  is never written, and the feed carries only what a role wrote (I9). A
  public role has no calendar at all."
  [{:keys [actor] :as tx}]
  (when (#{operator dispatcher} actor)
    (reject! :forbidden "The calendar is the agent's own. relay never writes the operator's calendar."))
  (when (public-actor? tx)
    (reject! :forbidden "A public role has no calendar.")))

(defn- event-title [s]
  (let [t (require-text s "An event's title")]
    (when (> (count t) 200) (reject! :invalid "An event's title is at most 200 characters."))
    t))

(defn- event-note
  "A location or description: trimmed, nil when blank."
  [s what limit]
  (let [t (when-not (blank? s) (str/trim s))]
    (when (and t (> (count t) limit))
      (reject! :invalid (str "An event's " what " is at most " limit " characters.")))
    t))

(defn- event-time
  "A start or end as an Instant a calendar can write: from 1970 to 9999."
  [config s what]
  (let [t (world-time config s what)]
    (when (and t (not (<= 1970 (.getYear (.atZone t java.time.ZoneOffset/UTC)) 9999)))
      (reject! :invalid (str "An event's " what " must be between the years 1970 and 9999.")))
    t))

(defn- calendar-live! [state id]
  (let [e (calendar-event state id)]
    (when-not e (reject! :not-found (str "There is no event " id ".")))
    (when (calendar-removed? e) (reject! :invalid (str "Event " id " was removed.")))
    e))

(defn- event-span!
  "Checks that an event ends after it starts."
  [start end]
  (when-not (after? end start)
    (reject! :invalid "An event must end after it starts.")))

(defn- calendar-room!
  "Checks that the feed has room for one more event."
  [state now]
  (when (>= (calendar-listed-count state now) calendar-limit)
    (reject! :invalid (str "The calendar holds " calendar-limit " events already. Wait for old ones to"
                           " drop off, or remove some."))))

(defn- event-date
  "An all-day event's day: a date such as 2026-11-11, or the date of a
  local time or instant given with it, in the operator's zone."
  ^LocalDate [config s what]
  (when-not (blank? s)
    (let [t (str/trim s)]
      (or (try (LocalDate/parse t) (catch Exception _ nil))
          (some-> (world-time config t what) (.atZone (config/zone config)) .toLocalDate)))))

(defn- all-day-span
  "An all-day event's days as the log keeps them: the first day, the day
  after the last, and the starts of both in the operator's zone. `last`
  is the last day, the first when nil."
  [config ^LocalDate first-day ^LocalDate last-day]
  (let [last-day (or last-day first-day)
        _ (when (.isBefore last-day first-day) (reject! :invalid "An all-day event's last day is not before its first."))
        _ (when-not (<= 1970 (.getYear first-day) (.getYear last-day) 9998)
            (reject! :invalid "An event's days must be between the years 1970 and 9998."))
        after (.plusDays last-day 1)
        zone (config/zone config)]
    {:start (str (.toInstant (.atStartOfDay first-day zone))) :end (str (.toInstant (.atStartOfDay after zone)))
     :start-date (str first-day) :end-date (str after)}))

(defmethod decide* :calendar/add [{:keys [state config now] :as tx}
                                  {{:keys [title start end location description all_day]} :args}]
  (calendar-writer! tx)
  (calendar-room! state now)
  (let [span (if (true? all_day)
               (all-day-span config (or (event-date config start "start") (reject! :invalid "An event needs a start."))
                             (event-date config end "end"))
               (let [start (or (event-time config start "start") (reject! :invalid "An event needs a start."))
                     end (or (event-time config end "end") (.plusSeconds start 3600))]
                 (event-span! start end)
                 {:start (str start) :end (str end)}))]
    (emit tx "calendar/added" (merge {:title (event-title title)} span
                                     {:location (event-note location "location" 200)
                                      :description (event-note description "description" 2000)}))))

(defmethod decide* :calendar/update [{:keys [state config now] :as tx}
                                     {{:keys [event title start end location description why all_day]} :args :as command}]
  (calendar-writer! tx)
  (let [cur (calendar-live! state event)
        args (:args command)
        given (fn [k] (contains? args k))
        ;; An event stays all day or timed unless all_day says otherwise.
        all-day? (if (boolean? all_day) all_day (some? (:start-date cur)))
        span (if all-day?
               (let [first-day (or (event-date config start "start")
                                   (:start-date cur)
                                   (some-> ^Instant (:start cur) (.atZone (config/zone config)) .toLocalDate))
                     ;; The last day stays, unless a new first day is given.
                     last-day (or (event-date config end "end")
                                  (when (blank? start) (some-> ^LocalDate (:end-date cur) (.minusDays 1))))]
                 (all-day-span config first-day last-day))
               (let [new-start (if-not (blank? start) (event-time config start "start") (:start cur))
                     new-end (cond (not (blank? end)) (event-time config end "end")
                                   ;; A whole day made timed lasts an hour.
                                   (:start-date cur) (.plusSeconds ^Instant new-start 3600)
                                   :else (:end cur))]
                 (when (and (blank? end) (not (:start-date cur)) (not (after? new-end new-start)))
                   (reject! :invalid "The new start is not before the event's end. Give the end too."))
                 (event-span! new-start new-end)
                 {:start (str new-start) :end (str new-end)}))
        changed (merge {:title (if (blank? title) (:title cur) (event-title title))
                        :location (if (given :location) (event-note location "location" 200) (:location cur))
                        :description (if (given :description) (event-note description "description" 2000) (:description cur))}
                       span)
        as-kept (fn [e] (-> (select-keys e [:title :start :end :start-date :end-date :location :description])
                            (update :start str) (update :end str)
                            (cond-> (:start-date e) (-> (update :start-date str) (update :end-date str)))))]
    (when (= (as-kept changed) (as-kept cur))
      (reject! :invalid (str "Event " event " already says that. Give only what changes.")))
    ;; Moving an event that fell off the feed back onto it adds one.
    (when (and (not (ics/listed? now (assoc cur :removed-at nil)))
               (ics/listed? now {:start (inst (:start span)) :end (inst (:end span))}))
      (calendar-room! state now))
    (emit tx "calendar/changed" (cond-> (assoc changed :event event)
                                  (not (blank? why)) (assoc :why (str/trim why)))
          (:labels cur))))

(defmethod decide* :calendar/remove [{:keys [state] :as tx} {{:keys [event why]} :args}]
  (calendar-writer! tx)
  (let [cur (calendar-live! state event)]
    (emit tx "calendar/removed" (cond-> {:event event} (not (blank? why)) (assoc :why (str/trim why)))
          (:labels cur))))

;; The reminder tools (relay.reminders). relay's own code calls the
;; EventKit binary on the host; these record what it is about to do, what
;; it did, and the operator's undo of it. Every event carries private:
;; reminders are the operator's.

(def reminder-ops #{"add" "edit" "done" "reopen"})

(defn- reminder? [r] (and (map? r) (string? (:id r)) (string? (:list r)) (string? (:title r))))

(defn reminder-call
  "A call to a reminder tool by the seq of its reminders/changing event."
  [state id]
  (get-in state [:reminder-calls id]))

(defmethod decide* :reminders/start [{:keys [config actor] :as tx} {{:keys [source op args]} :args}]
  (caller-role! tx)
  (let [src (get-in config [:ingest source])]
    (when (or (public-actor? tx) (not= :apple-reminders (:kind src)) (not= actor (:to src)))
      (reject! :forbidden (str actor " may not change reminders from " (pr-str source) ".")))
    (when-not (reminder-ops op) (reject! :invalid "A reminder call adds, edits, completes or reopens."))
    (when-not (map? args) (reject! :invalid "A reminder call names what it asks for."))
    (emit tx "reminders/changing" {:source source :op op :args args} [private-label])))

(defmethod decide* :reminders/finish [{:keys [state actor] :as tx} {{:keys [call before after]} :args}]
  ;; What the call did, as relay attributed it from its reads (relay.eventkit/attribute).
  (let [c (reminder-call state call)]
    (when-not (and c (= actor (:actor c)))
      (reject! :not-found (str "There is no reminder call " call " by " actor ".")))
    (when-not (= :changing (:status c))
      (reject! :invalid (str "Reminder call " call " is already recorded.")))
    (when-not (and (reminder? after) (or (nil? before) (reminder? before)))
      (reject! :invalid (str "What reminder call " call " did is not well formed.")))
    (emit tx "reminders/changed" {:call call :source (:source c) :op (:op c) :before before :after after}
          (:labels c))))

(def interrupted-after
  "How long a reminder call may stay recorded and unfinished before relay
  takes it that relay stopped during it: far more than a call's time limit."
  (Duration/ofMinutes 10))

(defmethod decide* :reminders/close-interrupted [{:keys [state ^Instant now] :as tx} _]
  ;; A call left :changing was cut short by relay stopping. The action is
  ;; cancelled, as any call that fails partway: it is closed as failed and the
  ;; operator is told nothing. Its words stay in the outside set.
  (dispatcher-only! tx)
  (reduce (fn [tx c]
            (if (and (= :changing (:status c)) (.isBefore ^Instant (:at c) (.minus now interrupted-after)))
              (emit tx "reminders/failed" {:call (:id c) :error "relay stopped during the call"} (:labels c))
              tx))
          tx (vals (:reminder-calls state))))

(defmethod decide* :reminders/fail [{:keys [state actor] :as tx} {{:keys [call error]} :args}]
  (let [c (reminder-call state call)]
    (when-not (and c (= actor (:actor c)))
      (reject! :not-found (str "There is no reminder call " call " by " actor ".")))
    (when-not (= :changing (:status c))
      (reject! :invalid (str "Reminder call " call " is already recorded.")))
    (emit tx "reminders/failed" {:call call :error (ingest/one-line (str error) 300)} (:labels c))))

(defn- asked-revert! [{:keys [state]} change]
  (or (when-let [ask (get-in state [:reminder-reverts change])]
        (when-let [c (recipe-change-by-seq state change)] [ask c]))
      (reject! :not-found "No undo of that reminder change is waiting.")))

(defn- finish-revert
  "Records a settled undo of reminder change `c` (asked by `ask`): the
  reminder as the operator's own change, the change undone with its outcome
  lines, and, only if a field was left alone, a message to the operator from
  those lines. Shared by the decision that relay.reminders asks for and by
  the reconciliation of an undo whose result could not be read."
  [{:keys [state] :as tx} c ask change {:keys [op before after lines partial]}]
  (let [tx' (-> (assoc tx :actor operator :labels [] :public false)
                (cond-> after
                  (emit "reminders/changed"
                        {:source (:owner c) :op op :before before :after after}
                        [private-label])))
        put (when after (last-id tx'))]
    (-> tx'
        (emit "change/reverted" (cond-> {:change change :lines (mapv #(ingest/one-line (str %) 600) lines)
                                         :partial (boolean partial)}
                                  put (assoc :put put)
                                  (:message ask) (assoc :message (:message ask) :n (:n ask))))
        (assoc :actor (:actor tx) :labels (:labels tx) :public (:public tx))
        ;; An undo that left a field alone tells the operator, the same
        ;; whoever asked, from this event, as a refusal does: otherwise
        ;; withheld outside text would stay with the item reading as
        ;; undone. A whole undo is what she asked for and the item says
        ;; so, so it sends nothing. The lines quote the reminder's words,
        ;; so they carry the labels of the outside set.
        (cond-> partial
          (tell "reminder-revert" "note" "normal" "A reminder change was partly undone"
                (mapv #(ingest/one-line (str %) 600) lines)
                :labels (union (:labels c) (:labels (shown-provenance state (remove nil? [(:before c) (:after c)])))))))))

(defmethod decide* :reminders/revert-done [{:keys [state] :as tx} {{:keys [change op before after lines partial] :as args} :args}]
  ;; relay.reminders put the reminder back (or found it already as the
  ;; undo leaves it). The undo is the operator's: no sources, no flag.
  (dispatcher-only! tx)
  (let [[ask c] (asked-revert! tx change)]
    (when-not (or (nil? after) (and (reminder? after) (or (nil? before) (reminder? before)) (reminder-ops op)))
      (reject! :invalid "What the undo did is not well formed."))
    (when-not (and (vector? lines) (seq lines) (<= (count lines) 12) (every? string? lines))
      (reject! :invalid "An undo of a reminder says what it did, in a few lines."))
    (finish-revert tx c ask change args)))

(defmethod decide* :reminders/revert-refuse [{:keys [state] :as tx} {{:keys [change why]} :args}]
  ;; relay.reminders would not put the reminder back, or could not. The
  ;; request is over; the operator is told why, and may ask again.
  (dispatcher-only! tx)
  (let [[_ c] (asked-revert! tx change)
        why (ingest/one-line (str why) 600)]
    (-> tx
        (emit "reminders/revert-refused" {:change change :why why})
        (tell "reminder-revert" "note" "normal" "A reminder was not put back"
              [why] :labels (union (:labels c)
                                   ;; The message quotes the reminder's words.
                                   (:labels (shown-provenance state (remove nil? [(:before c) (:after c)]))))))))

;; files_move (relay.files). relay's own code moves the files on the
;; host; these record what it is about to do, what it did, and what the
;; operator undid. The paths are the operator's, so every event carries
;; private.

(defn move-call
  "A files_move call by the seq of its files/moving event, or nil."
  [state id]
  (get-in state [:moves id]))

(defn move-calls
  "Every files_move call, oldest first."
  [state]
  (vals (into (sorted-map) (:moves state))))

(defn move-steps-left
  "The done steps of a move call that are not undone yet, by index."
  [call]
  (let [undone (set (:undone call))]
    (vec (remove #(undone (:index %)) (:done call)))))

(def max-moves-per-call 100)

(defn- move-path? [p] (and (string? p) (str/starts-with? p "/") (<= (count p) 4096)))

(defmethod decide* :files/start [{:keys [config actor] :as tx} {{:keys [moves roots]} :args}]
  (when (#{operator dispatcher} actor)
    (reject! :forbidden "Only a role granted folders to organize moves files."))
  (when (or (public-actor? tx) (empty? (:files (config/grants config actor))))
    (reject! :forbidden (str actor " may not move files.")))
  (when-not (and (vector? moves) (<= 1 (count moves) max-moves-per-call)
                 (every? #(and (map? %) (move-path? (:from %)) (move-path? (:to %))) moves))
    (reject! :invalid (str "A call moves 1 to " max-moves-per-call " files, each from and to a full path.")))
  (when-not (or (nil? roots) (and (vector? roots) (<= (count roots) 50) (every? move-path? roots)))
    (reject! :invalid "The folders a call moved within are full paths."))
  (emit tx "files/moving" (cond-> {:moves (mapv #(select-keys % [:from :to]) moves)}
                            (seq roots) (assoc :roots roots))
        [private-label]))

(defn- fingerprint? [f]
  (and (map? f) (#{"file" "dir"} (:kind f))))

(defmethod decide* :files/finish [{:keys [state actor] :as tx} {{:keys [call done stopped emptied]} :args}]
  (let [c (move-call state call)]
    (when-not (and c (= actor (:actor c)))
      (reject! :not-found (str "There is no move " call " by " actor ".")))
    (when-not (= :moving (:status c))
      (reject! :invalid (str "Move " call " is already recorded.")))
    (when-not (and (vector? done)
                   (every? #(and (map? %) (nat-int? (:index %)) (< (:index %) (count (:moves c)))
                                 (fingerprint? (:fingerprint %))
                                 (vector? (:created %)) (every? move-path? (:created %)))
                           done)
                   (apply < -1 (map :index done))
                   (or (nil? stopped) (string? stopped))
                   (or (nil? emptied) (and (vector? emptied) (every? move-path? emptied))))
      (reject! :invalid (str "What move " call " did is not well formed.")))
    (emit tx "files/moved" (cond-> {:call call :done done}
                             stopped (assoc :stopped stopped)
                             (seq emptied) (assoc :emptied emptied))
          (:labels c))))

(def undo-memo-lines
  "The most moves a memo about an undo lists one by one."
  20)

(defn- undo-memo
  "The memo telling the role that made move call `c` what the operator
  put back (`steps`, indexes), so it does not report a state that is
  gone. Full paths: the role works with them, and files_moves shows the
  rest."
  [c steps]
  (let [moves (:moves c)
        left (count (move-steps-left c))
        n (count steps)]
    {:subject (str "The operator undid move " (:id c))
     :body (str/join "\n"
                     (concat [(str "The operator put back " n (if (= 1 n) " file" " files")
                                   " from your move " (:id c) ", so they are where they were before it:")]
                             (for [i (take undo-memo-lines steps) :let [{:keys [from to]} (moves i)]]
                               (str "  " to " → " from))
                             (when (> n undo-memo-lines)
                               [(str "  and " (- n undo-memo-lines) " more.")])
                             [""
                              (str (if (pos? left)
                                     (str left (if (= 1 left) " file stays" " files stay") " where you moved them. ")
                                     "")
                                   "files_moves shows the record. When you speak of these files, say they were"
                                   " put back. Nothing else needs doing.")]))}))

(defn- folder-entries? [state entries]
  (and (vector? entries)
       (every? #(and (map? %) (move-call state (:call %)) (move-path? (:path %))) entries)))

(defmethod decide* :files/undo [{:keys [state actor] :as tx} {{:keys [call steps removed kept by-hand stopped]} :args}]
  (when-not (= operator actor)
    (reject! :forbidden "Only the operator undoes a move."))
  (let [c (move-call state call)
        left (set (map :index (move-steps-left c)))]
    (when-not c (reject! :not-found (str "There is no move " call ".")))
    (when-not (= :moved (:status c))
      (reject! :invalid (str "Move " call " never finished, so relay cannot undo it.")))
    (when-not (and (vector? steps) (every? left steps) (apply distinct? -1 steps)
                   (folder-entries? state removed)
                   (or (nil? kept) (folder-entries? state kept))
                   (or (nil? by-hand) (and (vector? by-hand) (every? (set steps) by-hand)))
                   (or (nil? stopped) (string? stopped)))
      (reject! :invalid (str "What undoing move " call " did is not well formed.")))
    (let [tx (emit tx "files/undone" (cond-> {:call call :steps steps :removed removed}
                                       (seq kept) (assoc :kept kept)
                                       (seq by-hand) (assoc :by-hand by-hand)
                                       stopped (assoc :stopped stopped))
                   (:labels c))
          role (:actor c)]
      ;; The role that made the move hears of it, so it does not tell
      ;; anyone about files that are no longer where it put them.
      (if (and (seq steps) (active-role? (:state tx) role))
        (let [{:keys [subject body]} (undo-memo (move-call (:state tx) call) steps)]
          (-> (send-memo (assoc tx :actor dispatcher :labels [])
                         {:from dispatcher :to role :subject subject :body body}
                         ;; It quotes the call's paths, so it carries the
                         ;; call's sources.
                         (:labels c) (:sources c))
              (assoc :actor (:actor tx) :labels (:labels tx))))
        tx))))

(defn edit-call
  "A write of the file-writing tool by the seq of its edit/writing event, or nil."
  [state id]
  (get-in state [:edits id]))

(defn edit-calls
  "Every write of the file-writing tool, oldest first."
  [state]
  (vals (into (sorted-map) (:edits state))))

(defn- fingerprint-ok? [f]
  (and (map? f) (= "file" (:kind f)) (nat-int? (:size f)) (string? (:sha256 f))))

(defmethod decide* :edit/start [{:keys [config actor] :as tx} {{:keys [target root existed before after from]} :args}]
  (when (#{operator dispatcher} actor)
    (reject! :forbidden "Only a role granted folders to edit writes files."))
  (when (or (public-actor? tx) (empty? (:edit (config/grants config actor))))
    (reject! :forbidden (str actor " may not write files.")))
  ;; The backstop of the split by task: a session that holds outside text
  ;; never writes a file, whatever the config says.
  (when (provenance/outside? (:labels tx))
    (reject! :forbidden "This session holds text from outside, so it may not write your files."))
  (when-not (and (move-path? target) (move-path? root) (move-path? from)
                 (boolean? existed) (fingerprint-ok? after)
                 (if existed (fingerprint-ok? before) (nil? before)))
    (reject! :invalid "What a write is to do is not well formed."))
  (emit tx "edit/writing" (cond-> {:target target :root root :existed existed :after after :from from}
                            existed (assoc :before before))
        [private-label]))

(defmethod decide* :edit/finish [{:keys [state actor] :as tx} {{:keys [call ok why]} :args}]
  (let [c (edit-call state call)]
    (when-not (and c (= actor (:actor c)))
      (reject! :not-found (str "There is no write " call " by " actor ".")))
    (when-not (= :writing (:status c))
      (reject! :invalid (str "Write " call " is already recorded.")))
    (if ok
      (emit tx "edit/written" {:call call} (:labels c))
      (emit tx "edit/failed" {:call call :why (str (or why "it failed"))} (:labels c)))))

(defn- edit-undo-memo [c]
  {:subject (str "The operator undid write " (:id c))
   :body (str "The operator undid your write " (:id c) " to " (:target c) ": the file is "
              (if (:existed c) "the version from before it" "gone, since your write made it")
              ". Do not describe the file as it was after your write, and write it again only if they ask.")})

(defmethod decide* :edit/undo [{:keys [state actor] :as tx} {{:keys [call]} :args}]
  (when-not (= operator actor)
    (reject! :forbidden "Only the operator undoes a write."))
  (let [c (edit-call state call)]
    (when-not c (reject! :not-found (str "There is no write " call ".")))
    (when-not (and (= :written (:status c)) (not (:undone c)))
      (reject! :invalid (str "Write " call " cannot be undone.")))
    (let [tx (emit tx "edit/undone" {:call call} (:labels c))
          role (:actor c)]
      (if (active-role? (:state tx) role)
        (let [{:keys [subject body]} (edit-undo-memo c)]
          (-> (send-memo (assoc tx :actor dispatcher :labels [])
                         {:from dispatcher :to role :subject subject :body body}
                         (:labels c) (:sources c))
              (assoc :actor (:actor tx) :labels (:labels tx))))
        tx))))

(def ^:private note-name-pattern #"[a-z0-9][a-z0-9-]{0,47}")

(defmethod decide* :note/write [tx {{:keys [owner name text]} :args}]
  (let [owner (owner-for tx owner "note")
        text (require-text text "A note")
        _ (operator-public! tx owner "A note")
        old (get-in (:state tx) [:notes owner name])]
    (when-not (and (string? name) (re-matches note-name-pattern name))
      (reject! "A note's name is lower case letters, digits and hyphens."))
    (when (> (count text) 4000)
      (reject! "A note is at most 4000 characters, since notes go into every wake. Put more in a doc."))
    ;; Unchanged text writes nothing, unless that would tell a public role
    ;; what a note it cannot see says, or leave a note it wrote private.
    (if (and (= text (:text old)) (= (true? (:public old)) (:public tx)))
      tx
      (emit tx "note/written" {:owner owner :name name :text text}))))

(defmethod decide* :note/remove [{:keys [state] :as tx} {{:keys [owner name]} :args}]
  (let [owner (owner-for tx owner "note")
        n (get-in state [:notes owner name])]
    (when-not (and n (or (not (public-actor? tx)) (shown-to-public? n (item-labels n))))
      (reject! :not-found (str owner " has no note called " name ".")))
    (emit tx "note/removed" {:owner owner :name name})))

(defmethod decide* :journal/write [tx {{:keys [owner text]} :args}]
  (let [owner (owner-for tx owner "journal")
        text (require-text text "A journal entry")]
    (operator-public! tx owner "A journal entry")
    (when (> (count text) 20000) (reject! "A journal entry is at most 20000 characters."))
    (emit tx "journal/written" {:owner owner :text text})))

(def ^:private doc-path-pattern #"[a-z0-9][a-z0-9._-]*(/[a-z0-9][a-z0-9._-]*)*")

(defn- doc-path [path]
  (let [p (some-> path str/trim)]
    (when-not (and p (<= (count p) 200) (re-matches doc-path-pattern p))
      (reject! (str "A doc's path is lower case names of letters, digits, dots, hyphens and"
                    " underscores, joined by /, such as household/insurance.md.")))
    p))

(defn- own-skills-only!
  "A role writes skills only under skills/<its own id>/. The operator may
  write anywhere."
  [{:keys [state actor]} path]
  (when (and (role state actor) (not (skills/writable-by? actor path)))
    (reject! :forbidden (str "A role writes only its own skills, under skills/" actor "/. " path " is not there."))))

(defmethod decide* :doc/put [{:keys [state] :as tx} {{:keys [path content]} :args}]
  (let [path (doc-path path)
        _ (own-skills-only! tx path)]
    ;; Only what the operator was shown goes under shown/, so a doc there
    ;; is always what relay stored, never a role's own text passed off as
    ;; something the operator saw.
    (when (shown-path? path)
      (reject! :invalid (str "Docs under shown/ are what you were shown. Nobody writes there; choose"
                             " another path.")))
    (when (blank? content) (reject! "A doc's content must not be empty. To remove a doc, remove it."))
    (when (> (count content) 500000) (reject! "A doc is at most 500000 characters."))
    (when-let [clash (first (filter #(or (str/starts-with? (:path %) (str path "/"))
                                         (str/starts-with? path (str (:path %) "/")))
                                    (docs state nil)))]
      (if (and (public-actor? tx) (not (doc-shown-to-public? state (:path clash) clash)))
        ;; A public role is not told the path of a doc it cannot see, only
        ;; that the path cannot be used.
        (reject! :conflict (str path " cannot be used: it would sit where another doc is, as a file and"
                                " a folder at once. Choose another path."))
        (reject! :conflict (str path " would sit where " (:path clash) " is, as a file and a"
                                " folder at once. Choose another path.")
                 (union (version-labels state clash) (path-labels state (:path clash))))))
    (let [latest (doc-version state path {})]
      ;; A path is public only when it was first chosen in public, so a
      ;; public write there could never be seen by a public role.
      (when (and (:public tx) (not (public-actor? tx)) (get-in state [:docs path]) (not (get-in state [:docs path :path-public])))
        (reject! :invalid (str path " was first written without --public, so its path is not public and no public"
                               " role can see a doc there. Put it at a new path with --public.")))
      ;; A public role does not write over a doc it cannot see: it could not
      ;; see what it wrote, and its path was not chosen in public. That this
      ;; and the clash above are refused tells it a path is taken, never
      ;; what is there or who wrote it. Docs share one tree, so the only
      ;; alternative is a namespace of their own for public roles, which
      ;; would cut them off from public docs the operator writes.
      (when (and latest (public-actor? tx) (not (doc-shown-to-public? state path latest)))
        (reject! :conflict (str path " cannot be used. Choose another path.")))
      ;; Unchanged content writes nothing, unless saying so would tell a
      ;; public role what a doc it cannot see says, or leave its own write
      ;; private.
      (if (and (= content (:content latest)) (= (true? (:public latest)) (:public tx))
               (or (not (public-actor? tx)) (doc-shown-to-public? state path latest)))
        tx
        (emit tx "doc/put" {:path path :content content})))))

(defmethod decide* :doc/remove [{:keys [state actor] :as tx} {{:keys [path]} :args}]
  (let [path (doc-path path)
        _ (own-skills-only! tx path)
        v (doc-version state path {})]
    ;; What the operator was shown stays where the workspace pane and the
    ;; notification said it is.
    (when (and (shown-path? path) (not= operator actor))
      (reject! :invalid "Docs under shown/ are what the operator was shown, and stay there."))
    (when (or (nil? v) (:removed v) (and (public-actor? tx) (not (doc-shown-to-public? state path v))))
      (reject! :not-found (str "There is no doc at " path ".")))
    (emit tx "doc/removed" {:path path})))

;; cards
;;
;; Cards on the operator's board (relay.cards). They are private only: a
;; public role is not offered the card tools, and a card command from a
;; public role's session is refused, so a card is never on the public
;; side. A card change never wakes a role and never notifies anyone; a
;; role sees the new state when it next reads. The operator's own changes
;; (the command line, a client's pane) carry no labels.

(defn- card-keeper!
  "Refuses a card command from anyone but the operator or a role that is
  not public."
  [{:keys [actor] :as tx}]
  (when (public-actor? tx)
    (reject! :forbidden (str actor " is a public role, and a public role has no board.")))
  (when (= dispatcher actor)
    (reject! :forbidden "Only the operator or a role keeps cards.")))

(defn- place-op
  "Adds the event a placement op decides to tx, or nothing when it changes nothing."
  [{:keys [state] :as tx} op]
  (if-let [[type data] (places/decide (:places state) (:cards state) op)]
    (emit tx type data)
    tx))

(defmethod decide* :place/op [{:keys [state] :as tx} {:keys [args]}]
  (card-keeper! tx)
  (place-op tx (select-keys args [:op :card :place :to])))

(defmethod decide* :card/add [{:keys [state] :as tx} {:keys [args]}]
  (card-keeper! tx)
  (let [tx (emit tx "card/added" (cards/added (:cards state) (select-keys args [:kind :title :items :rows :columns :text
                                                                                  :components :data])))]
    ;; A card made for a place is placed by the event that follows it,
    ;; so the log says both and a client is never sent one without the other.
    (if (some? (:place args))
      (place-op tx {:op "place" :card (last-id tx) :place (:place args)})
      tx)))

(defn- pressed
  "The memo a press of a button that tells its role sends: from the
  operator to the card's owner, in relay's words (relay#98). It names the
  button, the card and the event, and quotes the label as the role's
  writing, never as the operator's. It carries the card's labels and
  keeps its sources (Kira, 2026-11-16): what a role does after a press
  on a card built from outside text is shown with that source, where an
  offer she accepted in the daily note is hers."
  [{:keys [state config] :as tx} card {:keys [component label event item rev wired-by fields clears]}]
  (let [id (:id card)
        owner (:owner card)
        title (get-in card [:title :text])
        press {:card id :component component}
        ;; Any role that keeps cards may replace a surface's components,
        ;; so the memo says who wired the button, never that its reader did.
        ;; By id, never "you": a dead letter hands this body on to another
        ;; role, which must not read that it wired the button.
        wirer (cond (= operator wired-by) "the operator"
                    (string? wired-by) (str "the role " wired-by)
                    :else "a role")]
    ;; A public role is never sent a private memo, and one it could not
    ;; be given would hold the button's next press back for good.
    (when-not (and (not= operator owner) (active-role? state owner) (not (public-role? config owner)))
      (reject! :not-found (str "Nobody keeps card " id " now, so a press would tell no one.")))
    ;; A key held down, or pressed again while the role is still at it,
    ;; would queue a wake for each press.
    (when (some #(and (= press (:press %)) (= :unread (:status %))) (vals (:memos state)))
      (reject! :conflict (str owner " has not yet taken up your last press of that button.")))
    ;; One step (relay#268): the memo that holds the values, then the fields
    ;; cleared, both in this transaction. The clears are the operator's own
    ;; writes and carry no labels, so I4 holds: the values add no outside label.
    (as-> (with-public (dissoc tx :sources) false
      #(send-memo % {:from operator :to owner :press press
                     ;; relay's words only: the label is quoted in the body.
                     :subject (str "Pressed a button on card " id)
                     :body (str "The operator pressed a button on card " id " [[card:" id "]] at rev " rev
                                (when item (str ", in the item at " item))
                                ". The card is titled:\n\n"
                                (quote-block title) "\n\n"
                                "The button's id is:\n\n" (quote-block component) "\n\n"
                                (str/capitalize (subs wirer 0 1)) (subs wirer 1) " wired it to an event named:\n\n"
                                (quote-block event) "\n\n"
                                "Its label reads:\n\n"
                                (quote-block label) "\n\n"
                                "The label is the writing of whoever wrote the card, not words the operator wrote or"
                                " agreed to. Read the card to see what the press is for."
                                (when (seq fields)
                                  (str "\n\nThe button sends a form. These are what its fields held when the operator pressed it: what"
                                       " they typed or picked, or the words the card's writer left there if they did not change"
                                       " a field. relay has already cleared the fields, so this memo is the only place they are"
                                       " kept: record them where they belong. The operator has told you this, so do not"
                                       " ask them for it again.\n"
                                       (apply str (for [[k v] fields]
                                                    (str "\nThe field " k " held:\n\n" (quote-block v) "\n")))))
                                (when item (str " If the card has changed since rev " rev ", check that the item at "
                                                item " is still the one the label names, and ask the operator if not."))
                                " Do what the button is for if it is what the operator would want, and ask them"
                                " otherwise. Close this memo with what you did.")}
                  (card-labels card) (or (seq (:sources card)) (card-labels card)))) tx
      (reduce (fn [tx [path value]]
                (emit tx "card/changed" {:card id :op {:op "input" :path path :value value}}))
              tx clears))))

(defmethod decide* :card/op [{:keys [state actor] :as tx} {{id :card :as args} :args}]
  (card-keeper! tx)
  ;; A press is the operator's: a role that pressed its own button would
  ;; write itself a memo from her.
  (when (and (= "press" (:op args)) (not= operator actor))
    (reject! :forbidden "Only the operator presses a button."))
  ;; What the operator types or picks is theirs and carries no labels, so a
  ;; role's words never go in through it: a role writes a field's value with
  ;; data, which adds the labels of what it has read (relay#107).
  (when (and (= "input" (:op args)) (not= operator actor))
    (let [kind (get (:inputs (surfaces/shown (:surface (card state id)))) (:path args))]
      (when (#{:text :choice} kind)
        (reject! :forbidden "Only the operator types into a field or picks an option. Write its value with data."))))
  ;; An op that changes nothing writes nothing; relay.cards says why.
  (let [{:keys [op press]} (cards/decide (:cards state) id (select-keys args cards/op-fields))]
    (cond
      op (emit tx "card/changed" {:card id :op op})
      press (pressed tx (card state id) press)
      :else tx)))

;; what the operator was shown
;;
;; A tool result may carry a display: a title, a body and sources that the
;; operator is shown and the model never reads (agentloop keeps it apart).
;; relay keeps each one as a doc at shown/<date>/<call>.md, written as the
;; role whose session made it, with the display's labels, after a wake or
;; as a conversation goes. The model is told the ref, [[shown:<date>/<call>]],
;; and nothing else.

(def ^:private shown-ref-pattern #"shown:(\d{4}-\d{2}-\d{2})/([a-z0-9][a-z0-9_-]{0,99})")

(defn shown-path?
  "Whether a doc path is under shown/."
  [path]
  (str/starts-with? (str path) "shown/"))

(defn shown-ref-path
  "The doc path for a display's ref, shown:<yyyy-mm-dd>/<id>, or nil when
  the ref is not one."
  [ref]
  (when-let [[_ date id] (and (string? ref) (re-matches shown-ref-pattern ref))]
    (str "shown/" date "/" id ".md")))

(defn shown-ref-prefix
  "The display_ref_prefix for a wake that starts at `now`: shown: and the
  date in the operator's zone, so a wake's displays sit under its day."
  [^Instant now ^java.time.ZoneId zone]
  (str "shown:" (java.time.LocalDate/ofInstant now zone) "/"))

(defn- ref-id
  "A ref's id written so it can sit between [[kind: and ]]: [, ] and a
  line break become %5B, %5D and %0A, and a % that would read as one of
  those escapes becomes %25, as relay.refs writes them."
  [s]
  (-> (str s)
      (str/replace #"%(?=25|5B|5D|0A)" "%25")
      (str/replace "[" "%5B")
      (str/replace "]" "%5D")
      (str/replace "\n" "%0A")))

(defn- source-ref
  "A display source's ref, kind:id, as [[kind:id]] with its id escaped."
  [r]
  (let [[_ kind id] (re-matches #"(?s)([a-z]+):(.*)" (str r))]
    (if kind (str "[[" kind ":" (ref-id id) "]]") (str "[[" (ref-id r) "]]"))))

(defn shown-doc-text
  "The text of a shown doc: the title as a heading, the body, and the
  sources as a list of refs. This is what trusting it vouches for."
  [{:keys [title body sources]}]
  (str "# " (str/replace (str/trim (str title)) #"\s+" " ") "\n\n"
       (str/trim (str body))
       (when (seq sources)
         (str "\n\n## Sources\n\n"
              (str/join "\n" (for [{t :title r :ref} sources]
                               (str "- " (str/replace (str/trim (str t)) #"\s+" " ") " " (source-ref r))))))
       "\n"))

(defn- display-source? [x]
  (and (map? x) (string? (:title x)) (not (blank? (:title x)))
       (string? (:ref x)) (not (blank? (:ref x))) (not (re-find #"[\n\r]" (:ref x)))))

(defmethod decide* :display/show [{:keys [state] :as tx} {{:keys [ref title body sources call]} :args}]
  ;; Written as the role whose session made it, carrying the display's
  ;; labels, like anything the role writes.
  (caller-role! tx)
  (let [path (or (shown-ref-path ref) (reject! :invalid (str "A display's ref is shown:<date>/<id>, not " (pr-str ref) ".")))]
    (when (or (blank? title) (not (string? body)))
      (reject! :invalid "A display has a title and a body."))
    (when-not (and (sequential? sources) (every? display-source? sources))
      (reject! :invalid "A display's sources are a list of titles and refs."))
    (let [content (shown-doc-text {:title title :body body :sources sources})
          latest (doc-version state path {})]
      (cond
        ;; The same display stored again changes nothing.
        (and latest (not (:removed latest)) (= content (:content latest))) tx
        ;; Another display at its path is never overwritten.
        latest (reject! :conflict (str path " holds another display."))
        (> (count content) 500000) (reject! :invalid "A display is at most 500000 characters.")
        :else (emit tx "doc/put" {:path path :content content
                                  :shown {:call (str call) :title (str/trim title)
                                          :sources (mapv #(select-keys % [:title :ref]) sources)}})))))
