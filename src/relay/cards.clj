(ns relay.cards
  "Cards on the operator's board: small structured things the operator
  works through over days, such as a checklist or an accounts-by-month
  tracker. Pure. relay.core decides and folds card events through this
  namespace, which never requires relay.core.

  A card lives in the log as events. `added` checks a new card and gives
  the data of its card/added event, with the ids of its elements assigned;
  `decide` checks an op against a card and gives the op as its card/changed
  event records it. `add` and `change` fold those events into the cards,
  and invent nothing: every id is already in the event.

  The data says what a card means, never how to draw it. `text-form` is
  what a role reads and the command line prints, and `wire` is what a
  client is sent, with every text field already made safe to show.

  Three kinds have a fixed meaning. The fourth, surface, is a screen a
  role lays out itself from relay's catalog (relay.surfaces): components
  and the data they read. relay resolves it before anyone is shown it, so
  its text form and its wire form hold final strings. It is a card in
  every other way: the same events, board, limits and labels.

  A card's id is the seq of the event that added it. Its elements
  (checklist items, tracker rows, tracker columns) get small integer ids
  from counters of the card's own, starting at 1. Nothing a role chooses
  becomes an id.

  Labels: every text element (the title, each item, row and column, a
  note's text) keeps the labels of the event that last wrote it, and that
  event's seq as its :rev. Ticks, cell states, archive and restore carry no
  text, so they add no labels to the card. `text-labels` is the union of
  the labels of the text the card shows now; relay.core adds private.

  A surface keeps labels for its components and for its data model, not
  for each string: a path into a list is a position, and labels keyed by
  position would move when the list did. Each of the two is replaced when
  its whole part is, and every string of the surface is made safe with
  both. The operator's input carries no text, so it adds none."
  (:require [clojure.string :as str]
            [relay.json :as strict]
            [relay.provenance :as provenance]
            [relay.surfaces :as surfaces]
            [relay.text :as text])
  (:import (java.time Instant)))

(def operator
  "The actor of everything the operator does. relay.core's operator is this."
  "operator")

(def kinds
  "The kinds of card, a closed set. A kind's meaning never changes once
  shipped; a new one needs its own checks, ops, text form and wire form.
  A surface is the kind a role lays out itself (relay.surfaces)."
  ["checklist" "tracker" "note" "surface"])

(def cell-states
  "What a tracker cell can be. open is the default and is not stored."
  ["open" "done" "skip"])

(def ^:private all-kinds (set kinds))

(def ops
  "Every op, with the kinds it applies to, the arguments it needs, and
  whether it changes text, so that `seen` applies to it."
  {"retitle" {:kinds all-kinds :args [:text] :text :title}
   "archive" {:kinds all-kinds :args []}
   "restore" {:kinds all-kinds :args []}
   "add" {:kinds #{"checklist"} :args [:text]}
   "tick" {:kinds #{"checklist"} :args [:item]}
   "untick" {:kinds #{"checklist"} :args [:item]}
   "edit" {:kinds #{"checklist"} :args [:item :text] :text :item}
   "remove" {:kinds #{"checklist"} :args [:item]}
   "set" {:kinds #{"tracker"} :args [:row :column :state]}
   "add_row" {:kinds #{"tracker"} :args [:text]}
   "add_column" {:kinds #{"tracker"} :args [:text]}
   "rename_row" {:kinds #{"tracker"} :args [:row :text] :text :row}
   "rename_column" {:kinds #{"tracker"} :args [:column :text] :text :column}
   "remove_row" {:kinds #{"tracker"} :args [:row]}
   "remove_column" {:kinds #{"tracker"} :args [:column]}
   "write" {:kinds #{"note"} :args [:text] :text :note}
   ;; A surface's ops all need :seen, the card's rev: a path into a list
   ;; is a position, and against an older rev it could name another item.
   "components" {:kinds #{"surface"} :args [:components :seen]}
   "data" {:kinds #{"surface"} :args [:path :value :seen]}
   "input" {:kinds #{"surface"} :args [:path :value :seen]}
   ;; The operator's press of a Button, by its drawn id (relay#106).
   "press" {:kinds #{"surface"} :args [:component :seen]}})

(def op-fields
  "The fields of the one flat op shape that tools, the command line and
  clients all use."
  [:op :item :row :column :state :text :components :path :value :component :seen])

;; --- limits

(def max-line "The most characters (code points) in a title or an item, row or column." 200)
(def max-note "The most characters (code points) in a note." 8000)

(defn- characters
  "How many characters `s` holds, counted as code points, so an emoji
  outside the Basic Multilingual Plane is one, not a surrogate pair's two."
  [^String s]
  (.codePointCount s 0 (.length s)))
(def max-items "The most items on a checklist." 100)
(def max-rows "The most rows on a tracker." 40)
(def max-columns "The most columns on a tracker." 24)
(def max-active "The most cards on the board at once." 30)
(def max-sent
  "The most bytes a surface may come to as a client is sent it: its A2UI
  message and its text form together, as UTF-8. A board of max-active
  such cards is under half of the ten megabytes relay-tui reads in one
  line."
  128000)

;; --- refusals

(defn- refuse!
  "Refuses, as relay.core/reject! does: an ex-info carrying
  :relay/rejected. No refusal here quotes a card's text, only numbers and
  words of the caller's own, so none carries labels."
  ([message] (refuse! :invalid message))
  ([reason message] (throw (ex-info message {:relay/rejected reason}))))

(defn- union [& colls] (vec (sort (distinct (apply concat colls)))))

(defn- contaminated? [labels] (text/contaminated? labels))

;; --- queries

(defn active? [card] (= :active (:status card)))

(defn active-count [cards] (count (filter active? (vals cards))))

(defn- element-key
  "Where a card keeps the elements an op argument names."
  [arg]
  ({:item :items :row :rows :column :columns} arg))

(defn element [card arg id]
  (first (filter #(= id (:id %)) (get card (element-key arg)))))

(defn progress
  "{:done :total}: a checklist's items done of all of them, a tracker's
  cells done or skipped of rows times columns. Nil for a note."
  [{:keys [kind items rows columns cells]}]
  (case kind
    "checklist" {:done (count (filter :done items)) :total (count items)}
    "tracker" {:done (count cells) :total (* (count rows) (count columns))}
    nil))

(defn complete?
  "A checklist with at least one item and every item done, or a tracker
  with at least one cell and every cell done or skipped. Never a note."
  [card]
  (let [{:keys [done total]} (progress card)]
    (boolean (and total (pos? total) (= done total)))))

(defn surface-labels
  "The labels of everything a surface holds now: those of the write that
  last replaced its components, and those of every write to its data
  model since that was last replaced whole."
  [{:keys [labels]}]
  (union (:components labels) (:data labels)))

(defn text-elements
  "The text the card shows now: its title, items, rows, columns and note,
  and for a surface everything it holds, as one element."
  [{:keys [title items rows columns note surface]}]
  (concat [title] items rows columns (when note [note])
          (when surface [{:labels (surface-labels surface)}])))

(defn text-labels
  "The union of the labels of the text the card shows now. Removing an
  element, or writing it again clean, takes its labels off the card."
  [card]
  (apply union (map :labels (text-elements card))))

(defn revs
  "Each card's rev, by id."
  [cards]
  (into {} (map (fn [[id c]] [id (:rev c)])) cards))

(defn changed-since
  "The ids of the cards whose rev is not the one in `sent` (revs), in
  order."
  [sent cards]
  (vec (sort (keep (fn [[id c]] (when (not= (get sent id) (:rev c)) id)) cards))))

;; --- checking text

(defn line-text
  "One line of a card's text, trimmed: 1 to max-line characters, with no
  line break."
  [s what]
  (when-not (string? s) (refuse! (str what " must be text.")))
  (let [t (str/trim s)]
    (when (re-find #"[\n\r\u000b\u000c\u0085\u2028\u2029]" t)
      (refuse! (str what " is one line, with no line breaks.")))
    (when (empty? t) (refuse! (str what " must not be empty.")))
    (when (> (characters t) max-line) (refuse! (str what " is at most " max-line " characters.")))
    t))

(defn- note-text [s]
  (when-not (string? s) (refuse! "A note's text must be text."))
  (when (> (characters s) max-note) (refuse! (str "A note is at most " max-note " characters.")))
  s)

(defn- line-texts
  "A list of lines of text as elements with ids from 1."
  [xs what most plural]
  (when-not (or (nil? xs) (and (sequential? xs) (every? string? xs)))
    (refuse! (str plural " must be a list of text.")))
  (when (> (count xs) most)
    (refuse! (str "A card has at most " most " " (str/lower-case plural) ".")))
  (vec (map-indexed (fn [i t] {:id (inc i) :text (line-text t what)}) xs)))

;; --- adding a card


(defn- sendable!
  "Refuses a surface that keeps too much, cannot be drawn
  (relay.surfaces/drawn) or would be too large to send, so whatever is
  recorded is a card a role can read and every client can be sent.

  Every limit is checked on the surface with all its boxes unticked
  (relay.surfaces/unticked), which is the surface at its longest. A tick
  changes nothing about that surface, so a tick needs no check and is
  never refused by a limit.

  What is sent is measured as if an outsider had shaped it, with every
  link broken, which is as long as its text gets. The card's links,
  which travel beside its text, are not in the measure: each is an
  address the surface's text holds, so together they are bounded by the
  characters a surface may show."
  [surface]
  (let [longest (surfaces/unticked surface)
        written (surfaces/written-size longest)
        _ (when (> written surfaces/max-written)
            (refuse! (str "The surface's components and data would be " written " characters as JSON, and the most is "
                          surfaces/max-written ". Keep less in its data.")))
        drawn (surfaces/drawn longest)
        safe #(text/safe-text ["contaminated"] %)
        bytes (fn [^String s] (alength (.getBytes s "UTF-8")))
        ;; Both as the JSON they are sent in, since a quote or a
        ;; backslash is two bytes there.
        size (+ (bytes (strict/generate (surfaces/message "card" drawn safe)))
                (bytes (strict/generate (str/join "\n" (map #(str text/gutter %) (surfaces/lines (:root drawn) safe))))))]
    (when (> size max-sent)
      (refuse! (str "The surface would be " size " bytes as a client is sent it, and the most is " max-sent
                    ". Shorten its text or a list.")))))

(defn- room! [cards]
  (when (>= (active-count cards) max-active)
    (refuse! :conflict (str "The board holds at most " max-active " active cards. Archive one first."))))

(defn added
  "The data of the card/added event for a new card, or a refusal. `cards`
  are the cards there are now; `args` has :kind and :title, and :items for
  a checklist, :rows and :columns for a tracker, or :text for a note."
  [cards {:keys [kind title items rows columns text components data] :as args}]
  (when (nil? kind) (refuse! "A card needs a kind: checklist, tracker, note or surface."))
  (when-not (all-kinds kind)
    (refuse! (str "A card's kind is checklist, tracker, note or surface, not " (pr-str kind) ".")))
  (let [others (keep (fn [k] (when (some? (get args k)) (name k)))
                     (case kind
                       "checklist" [:rows :columns :text :components :data]
                       "tracker" [:items :text :components :data]
                       "note" [:items :rows :columns :components :data]
                       "surface" [:items :rows :columns :text]))]
    (when (seq others)
      (refuse! (str "A " kind " takes " (case kind
                                          "checklist" "items"
                                          "tracker" "rows and columns"
                                          "note" "text"
                                          "surface" "components and data")
                    ", not " (str/join " or " others) "."))))
  (room! cards)
  (let [title (line-text title "A card's title")]
    (case kind
      "checklist" (let [items (line-texts items "An item" max-items "Items")]
                    {:card-kind kind :title title :items items :next {:item (inc (count items))}})
      "tracker" (let [rows (line-texts rows "A row" max-rows "Rows")
                      columns (line-texts columns "A column" max-columns "Columns")]
                  {:card-kind kind :title title :rows rows :columns columns
                   :next {:row (inc (count rows)) :column (inc (count columns))}})
      "note" {:card-kind kind :title title :text (note-text (or text "")) :next {}}
      "surface" (let [components (surfaces/components! components)
                      data (surfaces/data! data)]
                  ;; Whatever is recorded can be drawn and sent.
                  (sendable! {:components components :data data})
                  {:card-kind kind :title title :components components :data data :next {}}))))

;; --- deciding an op

(defn- number! [op v what]
  (when (nil? v) (refuse! (str op " needs " what ".")))
  (when-not (integer? v) (refuse! (str what " must be a number."))))

(defn- element! [card op arg id]
  (number! op id (name arg))
  (or (element card arg id)
      (refuse! :not-found (str "Card " (:id card) " has no " (name arg) " " id "."))))

(defn- stale!
  "Refuses a text edit or an archive made by a client that last saw rev
  `seen`, when what it acts on was written after that."
  [what {:keys [rev]} seen]
  (when (some? seen)
    (when (> rev seen)
      (refuse! :conflict (str what " was changed at rev " rev ", after rev " seen
                              ". Read the card again before you change it.")))))

(defn- unchanged
  "What `decide` gives for an op that would change nothing: the message,
  and the labels of the text it says something about."
  [message & [labels]]
  {:unchanged message :labels (vec labels)})

(defn decide
  "What op `raw` does to card `id` among `cards`: {:op decided}, the op
  as its card/changed event records it, with any id it assigns written
  in; {:unchanged message :labels} when it would change nothing; or a
  refusal. `seen`, a rev, makes an edit of text written after it a
  refusal, so a stale edit never overwrites a newer one, and an archive
  of a card changed in any way after it a refusal, so the card archived
  is the one the client showed. Ticks and cell states are last writer
  wins."
  [cards id {:keys [op item row column state text components path value component seen] :as raw}]
  (let [card (get cards id)
        spec (get ops op)]
    (when-not card (refuse! :not-found (str "There is no card " id ".")))
    (when (nil? op)
      (refuse! (str "A card op needs an op: " (str/join ", " (sort (keys ops))) ".")))
    (when-not spec
      (refuse! (str "There is no card op " (pr-str op) ". The ops are " (str/join ", " (sort (keys ops))) ".")))
    ;; A rev past the card's own cannot be one a client read, and would
    ;; switch the stale-edit check off.
    (when (some? seen)
      (when-not (integer? seen) (refuse! "seen must be a rev, a number."))
      (when (or (neg? seen) (> seen (:rev card)))
        ;; A surface's op is not told the rev the card is at: see below.
        (refuse! (if (#{"components" "data" "input" "press"} op)
                   "seen must be a rev you read. Read the card again for it."
                   (str "seen must be a rev you read: card " id " is at rev " (:rev card) ".")))))
    (when-not ((:kinds spec) (:kind card))
      (refuse! (str op " is not an op on a " (:kind card) ". A " (:kind card) "'s ops are "
                    (str/join ", " (sort (keep (fn [[o s]] (when ((:kinds s) (:kind card)) o)) ops))) ".")))
    (when (and (not (active? card)) (not= "restore" op))
      (refuse! (str "Card " id " is archived. Restore it first.")))
    (let [decided (fn [m] {:op (merge {:op op} m)})
          {:keys [next]} card]
      (case op
        "retitle" (let [t (line-text text "A card's title")]
                    (stale! "The title" (:title card) seen)
                    (if (= t (get-in card [:title :text]))
                      (unchanged (str "Card " id " already has that title.") (get-in card [:title :labels]))
                      (decided {:text t})))
        "archive" (do (stale! (str "Card " id) card seen) (decided {}))
        "restore" (if (active? card)
                    (unchanged (str "Card " id " is already on the board."))
                    (do (room! cards) (decided {})))
        "add" (let [t (line-text text "An item")]
                (when (>= (count (:items card)) max-items)
                  (refuse! (str "A checklist has at most " max-items " items.")))
                (decided {:item (:item next) :text t}))
        ("tick" "untick") (let [el (element! card op :item item)
                                done (= "tick" op)]
                            (if (= done (:done el))
                              (unchanged (str "Item " item " is already " (if done "ticked" "unticked") "."))
                              (decided {:item item})))
        "edit" (let [el (element! card op :item item)
                     t (line-text text "An item")]
                 (stale! (str "Item " item) el seen)
                 (if (= t (:text el))
                   (unchanged (str "Item " item " already says that.") (:labels el))
                   (decided {:item item :text t})))
        "remove" (do (element! card op :item item) (decided {:item item}))
        "set" (do (element! card op :row row)
                  (element! card op :column column)
                  (when-not (some #{state} cell-states)
                    (refuse! (str "A cell's state is open, done or skip, not " (pr-str state) ".")))
                  (if (= state (get-in card [:cells [row column]] "open"))
                    (unchanged (str "Row " row ", column " column " is already " state "."))
                    (decided {:row row :column column :state state})))
        ("add_row" "add_column") (let [arg (if (= "add_row" op) :row :column)
                                       [most plural] (if (= :row arg) [max-rows "rows"] [max-columns "columns"])
                                       t (line-text text (str "A " (name arg)))]
                                   (when (>= (count (get card (element-key arg))) most)
                                     (refuse! (str "A tracker has at most " most " " plural ".")))
                                   (decided {arg (get next arg) :text t}))
        ("rename_row" "rename_column") (let [arg (if (= "rename_row" op) :row :column)
                                             n (if (= :row arg) row column)
                                             el (element! card op arg n)
                                             t (line-text text (str "A " (name arg)))]
                                         (stale! (str (str/capitalize (name arg)) " " n) el seen)
                                         (if (= t (:text el))
                                           (unchanged (str (str/capitalize (name arg)) " " n " already says that.")
                                                      (:labels el))
                                           (decided {arg n :text t})))
        ("remove_row" "remove_column") (let [arg (if (= "remove_row" op) :row :column)
                                             n (if (= :row arg) row column)]
                                         (element! card op arg n)
                                         (decided {arg n}))
        "write" (let [t (note-text text)]
                  (stale! "The note" (:note card) seen)
                  (if (= t (get-in card [:note :text]))
                    (unchanged (str "Card " id "'s note already says that.") (get-in card [:note :labels]))
                    (decided {:text t})))
        ("components" "data" "input" "press")
        (let [{:keys [surface]} card
              held (surface-labels surface)]
          (when (nil? seen) (refuse! (str op " needs seen: the card's rev when you read it.")))
          ;; The refusal does not say which rev the card is at. A caller
          ;; given it could send the same op again without reading, and
          ;; the path in it would name whatever moved into that place.
          (when (> (:rev card) seen)
            (refuse! :conflict (str "Card " id " has changed since rev " seen
                                    ". Read the card again before you change it.")))
          (case op
            "components" (let [cs (surfaces/components! components)]
                           (sendable! (assoc surface :components cs))
                           (if (= cs (:components surface))
                             (unchanged (str "Card " id " already has those components.") held)
                             (decided {:components cs})))
            "data" (let [p (surfaces/path path)]
                     (when-not (:absolute? p)
                       (refuse! "data needs a path from the top of the data model, such as /items/0/done, or / for all of it."))
                     (when-not (contains? raw :value)
                       (refuse! "data needs a value. A null value removes what is at the path."))
                     (let [data (if (nil? value)
                                  (surfaces/removed (:data surface) p)
                                  (surfaces/written (:data surface) p value))]
                       (sendable! (assoc surface :data data))
                       (if (= data (:data surface))
                         (unchanged (str "Card " id "'s data already holds that.") held)
                         (decided {:path path :value (when (some? value) (surfaces/plain value))}))))
            "input" (let [shown (surfaces/shown surface)
                          kind (when (string? path) (get (:inputs shown) path))
                          now (when kind (surfaces/at (:data surface) (:parts (surfaces/path path))))
                          same! (fn [same? what]
                                  (if same? (unchanged (str "That " what " already holds that.")) nil))]
                      (case kind
                        :checkbox (do (when-not (boolean? value) (refuse! "A checkbox takes true or false."))
                                      (if (= value (true? now))
                                        (unchanged (str "That box is already " (if value "ticked" "unticked") "."))
                                        ;; No limit is checked: they were, on the
                                        ;; surface with this box unticked.
                                        (decided {:path path :value value})))
                        ;; The operator's words: one line, as long as the
                        ;; surface was checked for (relay.surfaces/unticked).
                        :text (do (when-not (and (string? value) (<= (characters value) surfaces/max-input)
                                                 (not (re-find #"\p{Cc}" value)))
                                    (refuse! (str "A text field takes one line of text, at most " surfaces/max-input " characters.")))
                                  (or (same! (= value now) "field")
                                      (decided {:path path :value value})))
                        :choice (let [{:keys [values multiple?]} (get (:choices shown) path)]
                                  (when-not (and (vector? value) (every? string? value) (apply distinct? (conj value ""))
                                                 (every? (set values) value) (or multiple? (<= (count value) 1)))
                                    (refuse! (str "A choice takes a list of the values of its options"
                                                  (when-not multiple? ", one at most") ".")))
                                  (or (same! (= value now) "choice")
                                      (decided {:path path :value value})))
                        (refuse! :not-found (str "Nothing on card " id " takes input at that path."))))
            ;; A press finds the button in the surface as drawn at the
            ;; rev the operator saw, so what is pressed is what was shown.
            ;; One that sets a box is that box's input; one that tells the
            ;; role changes nothing on the card, and relay.core writes the
            ;; role's memo from :press.
            "press" (let [b (when (string? component) (surfaces/button (:root (surfaces/shown surface)) component))
                          {:keys [event call path value]} (:action b)]
                      (cond
                        (nil? b) (refuse! :not-found (str "Nothing on card " id " is a button with that id."))
                        event {:press (cond-> {:component component :label (get-in b [:child :text]) :event event
                                               :item (:item b) :rev seen :wired-by (:wired-by surface)}
                                        (seq (:context (:action b)))
                                        (assoc :fields (surfaces/fields (surfaces/shown surface) (:data surface) (:context (:action b)))
                                               ;; relay clears the form in the press's own step
                                               ;; (relay#268), never a role in a later wake.
                                               :clears (surfaces/clears (surfaces/shown surface) (:data surface) (:context (:action b)))))}
                        (and (= surfaces/set-input call)
                             (not= :checkbox (get (:inputs (surfaces/shown surface)) (surfaces/path-text (:parts (surfaces/path path))))))
                        (refuse! :conflict (str "The Button " component " sets " path ", where no CheckBox is bound."))
                        (= surfaces/set-input call)
                        (if (= value (true? (surfaces/at (:data surface) (:parts (surfaces/path path)))))
                          (unchanged (str "That box is already " (if value "ticked" "unticked") "."))
                          {:op {:op "input" :path path :value value}})
                        :else (refuse! :not-found (str "Nothing on card " id " is a button with that id."))))))))))

;; --- folding events

(defn- written
  "A text element as an event writes it."
  [{:keys [seq labels]} m]
  (assoc m :labels (union labels) :rev seq))

(defn- event-sources
  "The sources an event recorded (relay.provenance), or for one that
  recorded none, what its labels name."
  [{:keys [sources labels]}]
  (if (sequential? sources) (vec sources) (provenance/sources labels)))

(defn add
  "The cards once a card/added event is folded in."
  [cards {:keys [seq at actor data] :as event}]
  (let [{:keys [card-kind title items rows columns text next components]} data
        el #(written event (select-keys % [:id :text]))]
    (assoc cards seq
           (cond-> {:id seq :kind card-kind :owner actor :added-at (Instant/parse at) :rev seq :role-rev seq
                    :status :active :title (written event {:text title}) :next next
                    :sources (event-sources event)}
             (= "checklist" card-kind) (assoc :items (mapv #(assoc (el %) :done false) items))
             (= "tracker" card-kind) (assoc :rows (mapv el rows) :columns (mapv el columns) :cells {})
             (= "note" card-kind) (assoc :note (written event {:text text}))
             (= "surface" card-kind) (assoc :surface {:components (surfaces/plain components)
                                                      ;; Who wrote the components a press names
                                                      ;; to the role it tells (relay#106).
                                                      :wired-by actor
                                                      :data (surfaces/plain (:data data))
                                                      :labels {:components (union (:labels event))
                                                               :data (union (:labels event))}})))))

(defn- update-element [card arg id f]
  (update card (element-key arg) (fn [els] (mapv #(if (= id (:id %)) (f %) %) els))))

(defn- remove-element [card arg id]
  (update card (element-key arg) (fn [els] (filterv #(not= id (:id %)) els))))

(defn- append-element
  "A new element at the end, its id taken from the op, and the card's
  counter moved past it."
  [card arg el]
  (-> card
      (update (element-key arg) conj el)
      (update-in [:next arg] #(max (or % 1) (inc (:id el))))))

(defn apply-op
  "A card once a decided op, written by `event`, is applied to it."
  [card {:keys [op item row column state text components path value]} event]
  (let [rewrite #(written event (assoc % :text text))]
    (case op
      "retitle" (update card :title rewrite)
      "archive" (assoc card :status :archived)
      "restore" (assoc card :status :active)
      "add" (append-element card :item (written event {:id item :text text :done false}))
      "tick" (update-element card :item item #(assoc % :done true))
      "untick" (update-element card :item item #(assoc % :done false))
      "edit" (update-element card :item item rewrite)
      "remove" (remove-element card :item item)
      "set" (if (= "open" state)
              (update card :cells dissoc [row column])
              (assoc-in card [:cells [row column]] state))
      "add_row" (append-element card :row (written event {:id row :text text}))
      "add_column" (append-element card :column (written event {:id column :text text}))
      "rename_row" (update-element card :row row rewrite)
      "rename_column" (update-element card :column column rewrite)
      "remove_row" (-> (remove-element card :row row)
                       (update :cells #(into {} (remove (fn [[[r _] _]] (= r row))) %)))
      "remove_column" (-> (remove-element card :column column)
                          (update :cells #(into {} (remove (fn [[[_ c] _]] (= c column))) %)))
      "write" (update card :note rewrite)
      ;; Replacing a whole part of a surface replaces that part's labels;
      ;; a write to one path of the data adds the writer's to them.
      "components" (-> card
                       (assoc-in [:surface :components] (surfaces/plain components))
                       (assoc-in [:surface :wired-by] (:actor event))
                       (assoc-in [:surface :labels :components] (union (:labels event))))
      ;; The data's labels are replaced only when all of it was: a
      ;; write at / of an object. Any other write, one that could not
      ;; be applied included, adds the writer's to them.
      "data" (let [p (surfaces/path path)
                   whole? (and (:absolute? p) (empty? (:parts p)) (map? (surfaces/plain value)))]
               (-> card
                   (update-in [:surface :data] surfaces/folded p value)
                   (update-in [:surface :labels :data] #(if whole? (union (:labels event)) (union % (:labels event))))))
      ;; A box's true or false, a typed line or a pick. The operator's
      ;; adds no labels. A role may still tick a box, and a tick a form
      ;; sends is a value like any other, so the role's labels join the
      ;; data's as a data write's do (relay#107 review).
      "input" (-> card
                  (update-in [:surface :data] surfaces/folded (surfaces/path path) value)
                  (update-in [:surface :labels :data] union (:labels event))))))

(defn change
  "The cards once a card/changed event is folded in. A card keeps the
  sources of every event that wrote it, as a move does: an edit shaped by
  a page makes the card shaped by it too.

  A card has two numbers. :rev is the seq of the last event that changed
  it, whoever wrote it, and is what a stale edit is checked against.
  :role-rev is the seq of the last change that was not the operator's
  own: a role's op, whether on its components, its data or anything else
  (relay#306). The operator's field save, tick, edit and archive, and the
  clearing of a form that a press makes, are the operator's and leave it
  where it was. A client times the wait before a button can be pressed
  (relay#98) from it, so only a change that may have put another button
  under the operator's key starts the wait."
  [cards {:keys [seq actor data] :as event}]
  (update cards (:card data) #(-> (apply-op % (:op data) event)
                                  (assoc :rev seq)
                                  (cond-> (not= operator actor) (assoc :role-rev seq))
                                  (update :sources (fn [ss] (provenance/sources (concat ss (event-sources event))))))))

;; --- the text form

(defn- plain-mark [_labels s] s)

(defn- plain-block [_labels s]
  (map #(str text/gutter %) (str/split s #"\n" -1)))

(defn- header [{:keys [id kind rev] :as card} mark]
  (let [{:keys [done total] :as p} (progress card)]
    (str "Card " id ": " (mark (get-in card [:title :labels]) (get-in card [:title :text]))
         " (" kind
         (when p (str ", " done " of " total " done"))
         (when (complete? card) ", complete")
         (when-not (active? card) ", archived")
         ;; The rev is what an edit passes as `seen`, so every reader
         ;; of the text form (roles, the CLI) can give it.
         ", rev " rev
         ") [[card:" id "]]")))

(defn- tracker-lines [{:keys [rows columns cells]} mark]
  (let [col-text (fn [c] (mark (:labels c) (:text c)))]
    (concat
     [(if (seq columns)
        (str "Columns: " (str/join ", " (for [c columns] (str (:id c) " " (col-text c)))))
        "Columns: none yet")]
     (if (empty? rows)
       ["No rows yet."]
       (for [r rows
             :let [states (for [c columns] (get cells [(:id r) (:id c)] "open"))]]
         (str "Row " (:id r) " " (mark (:labels r) (:text r)) ": "
              (cond (empty? columns) "no columns yet"
                    (apply = states) (str "all " (first states))
                    :else (str/join ", " (map (fn [c s] (str (col-text c) " " s)) columns states)))))))))

(defn text-lines
  "A card as lines of text, with the ids of its elements so a role can
  name them in an op. Every element's text is one line (decide makes
  sure), and a note's text sits behind relay.text's gutter. `mark` (fn
  [labels text]) and `block` (fn [labels text] lines) render one-line
  and multi-line text from a source with those labels; by default they
  leave it as it is. A surface is shown as relay resolved it, each of its
  strings through `mark`."
  ([card] (text-lines card {}))
  ([{:keys [kind items note] :as card} {:keys [mark block] :or {mark plain-mark block plain-block}}]
   (vec (concat
         [(header card mark)]
         (case kind
           "checklist" (if (empty? items)
                         ["No items yet."]
                         (for [{:keys [id text done labels]} items]
                           (str (if done "[x] " "[ ] ") id " " (mark labels text))))
           "tracker" (tracker-lines card mark)
           "note" (if (str/blank? (:text note))
                    ["The note is empty."]
                    (block (:labels note) (:text note)))
           ;; Every line of a surface is the role's layout, so each sits
           ;; behind the gutter, and none can pass for a line of relay's.
           "surface" (let [labels (surface-labels (:surface card))]
                       (map #(str text/gutter %)
                            (surfaces/lines (:root (surfaces/shown (:surface card))) #(mark labels %))))
           [])))))

(defn text-form
  "A card as one text: what roles read, what the command line prints,
  and what a client shows for a kind it does not know."
  ([card] (text-form card {}))
  ([card opts] (str/join "\n" (text-lines card opts))))

;; --- the wire form

(defn- wire-element [{:keys [id text labels rev]}]
  (cond-> {"text" (text/safe-text labels text) "outsider" (contaminated? labels) "rev" rev}
    id (assoc "id" id)))

(defn shown-texts
  "The text a card shows, as [labels text] pairs in the order it is
  drawn: its title, items, rows, columns and note, and for a surface
  each string it shows, as relay resolved it (relay.surfaces/strings),
  with the surface's labels. A surface's strings are read here and not
  in what its role wrote, where a text that formatString joins does not
  exist yet, and each is a text of its own, so nothing is found across
  two of them."
  [{:keys [surface] :as card}]
  (concat (for [el (text-elements card) :when (string? (:text el))] [(:labels el) (:text el)])
          (when surface
            (let [held (surface-labels surface)]
              (for [s (surfaces/strings surface)] [held s])))))

(defn links
  "The live links a card's outside text holds, in order, each once, for
  a card handed over with relay's live links under :live
  (relay.core/with-live). Clean text has none: it is shown as written."
  [card]
  (vec (distinct (mapcat (fn [[labels s]]
                           (when (contaminated? labels) (text/links-in (:live card) s)))
                         (shown-texts card)))))

(defn wire
  "A card as a client is sent it: string keys, JSON-ready, and every text
  field already safe to show (text/safe-text), with outsider beside it when it
  is contaminated. A surface's strings all go by the surface's labels,
  and its outsider is said once, for all of it. A client works nothing
  out for itself. `labels` is what
  reading the card adds (relay.core/card-labels). `text` is the text form,
  for a client that does not know the kind. Its text is inert: every
  link in outside text is broken. The live links that text holds travel
  beside it, under links (relay.text/listed), for a card handed over
  with relay's live links under :live (relay.core/with-live)."
  [{:keys [id kind status rev role-rev owner added-at title items rows columns cells note surface] :as card} labels]
  (let [p (progress card)]
    (cond-> (merge (text/listed (links card))
                   {"id" id "kind" kind "status" (name status) "complete" (complete? card)
             "rev" rev "roleRev" role-rev "owner" owner "addedAt" (str added-at)
             "title" (wire-element title)
             "labels" (vec labels)
             "text" (text-form card {:mark (fn [ls s] (text/visible (text/for-operator ls s)))
                                     :block (fn [ls s] (map text/visible (text/block ls s)))})})
      p (assoc "progress" {"done" (:done p) "total" (:total p)})
      (= "checklist" kind) (assoc "items" (mapv #(assoc (wire-element %) "done" (:done %)) items))
      (= "tracker" kind) (assoc "rows" (mapv wire-element rows)
                                "columns" (mapv wire-element columns)
                                ;; Only the cells that are not open.
                                "cells" (vec (for [[[r c] s] (sort-by key cells)]
                                               {"row" r "column" c "state" s})))
      (= "note" kind) (assoc "note" (wire-element note))
      ;; A surface as A2UI: one createSurface that builds it from nothing,
      ;; resolved, so every string in it is one relay made safe whole.
      (= "surface" kind) (assoc "surface"
                                (let [held (surface-labels surface)]
                                  {"outsider" (contaminated? held)
                                   "a2ui" [(surfaces/message (str "card_" id) (surfaces/shown surface)
                                                             #(text/safe-text held %))]})))))

;; --- what an op did, in words

(defn confirmation
  "A short sentence saying what a decided op did to card `id`. It quotes
  no card text, so it carries no labels. With `rev`, the seq of the event
  that recorded the op, an op on a surface also says the card's rev now,
  which the next op on it has to give as seen."
  ([id op rev]
   (str (confirmation id op)
        (when (#{"components" "data" "input"} (:op op)) (str " The card is at rev " rev " now."))))
  ([id {:keys [op item row column state]}]
  (case op
    "retitle" (str "Retitled card " id ".")
    "archive" (str "Archived card " id ".")
    "restore" (str "Put card " id " back on the board.")
    "add" (str "Added item " item " to card " id ".")
    "tick" (str "Ticked item " item " on card " id ".")
    "untick" (str "Unticked item " item " on card " id ".")
    "edit" (str "Changed item " item " on card " id ".")
    "remove" (str "Removed item " item " from card " id ".")
    "set" (str "Set row " row ", column " column " of card " id " to " state ".")
    "add_row" (str "Added row " row " to card " id ".")
    "add_column" (str "Added column " column " to card " id ".")
    "rename_row" (str "Renamed row " row " on card " id ".")
    "rename_column" (str "Renamed column " column " on card " id ".")
    "remove_row" (str "Removed row " row " from card " id ".")
    "remove_column" (str "Removed column " column " from card " id ".")
    "write" (str "Wrote the note on card " id ".")
    "components" (str "Replaced the components of card " id ".")
    "data" (str "Wrote the data of card " id ".")
    "input" (str "Set that input on card " id "."))))
