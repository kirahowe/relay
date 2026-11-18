(ns relay.places
  "Where surfaces are placed: the arrangement of the app, as data in the
  log. Pure. relay.core folds place events through this namespace and
  asks it for the arrangement a client draws.

  A place is a value. The first kind of place is a page: a title, and an
  order among the pages. A page is listed in a client's sidebar and
  drawn in its main area. Later places (a home screen, a spot inside a
  conversation, a sidebar slot) are new kinds of value that `place-of`,
  `fold` and `arrangement` learn, with no change to events already
  written.

  What a role says is a place such as {\"page\": \"Grants\"}: the title of
  a page, which names it if it exists and makes it if not. A client says
  {\"id\": \"page-41\"}. What an event records is the place as decided,
  with an existing page named by its id so a fold never searches for it:
  {:kind \"page\" :page 41}; the event that makes a page records
  {:kind \"page\" :title \"Grants\"}, and the page's id is that event's
  seq.

  Three events. `place/added` puts a card at a place, `place/moved`
  moves a card within its place or a page among the pages, and
  `place/removed` takes a card from a place, or a whole page. Any card
  (relay.cards) that is active may be placed: a checklist, a tracker, a
  note or a surface. A page is one slot. It holds one card, and a card is
  on one page: placing a card on a page replaces the page's card, which
  goes back to the board, and takes the card off any page it was on.
  Whatever the events say, the arrangement names only active cards, each
  on one page, and drops a page whose card is archived until the card is
  restored: the events are a record of what was asked, and the arrangement
  is what is true now. The same events always fold to the same
  arrangement.

  The board is a page relay places itself: it is first in the
  arrangement, it has no events, and it holds the cards that are on no
  page. Nobody moves or removes it.

  Labels: a page's title is text a role wrote, so it keeps the labels of
  the event that wrote it, as a card's title does, and a client is sent
  it made safe with them."
  (:require [clojure.string :as str]
            [relay.cards :as cards]
            [relay.text :as text]))

(def empty-places "No page, nothing placed." {:pages []})

(def board-id "The id of the board page, which relay places." "board")

(def max-pages "The most pages." 12)

(def max-title "The longest page title, in characters." 40)

(def ops "The placement ops a role or a client may ask for." #{"place" "move" "unplace"})

(def op-fields "The fields they take beside :card and :op." [:place :to])

;; --- places as values

(defn- refuse!
  ([message] (refuse! :invalid message))
  ([reason message] (throw (ex-info message {:relay/rejected reason}))))

(defn page-id
  "The wire id of the page with this number."
  [n]
  (str "page-" n))

(defn- parse-page-id [s]
  (when-let [[_ n] (and (string? s) (re-matches #"page-([1-9][0-9]{0,17})" s))]
    (parse-long n)))

(defn- normal
  "A title as pages are told apart by it: hidden characters taken out,
  compatibility forms folded (a fullwidth letter is its plain letter),
  trimmed, runs of space as one, lower case. Two titles that draw the
  same fold to the same text."
  [s]
  (str/lower-case
   (str/replace (str/trim (java.text.Normalizer/normalize (text/without-hidden (str s)) java.text.Normalizer$Form/NFKC))
                #"\s+" " ")))

(defn- title! [s]
  (let [t (str/replace (cards/line-text s "A page's title") #"\s+" " ")
        folded (normal t)]
    (when (> (.codePointCount ^String t 0 (count t)) max-title)
      (refuse! (str "A page's title is at most " max-title " characters.")))
    (when (empty? folded)
      (refuse! "A page's title needs letters that show."))
    (when (= folded "board")
      (refuse! (str "\"Board\" is the name of relay's own first page. Title this page for what it keeps"
                    " track of, such as \"Grants\".")))
    (when (some :word (text/lookalike-findings t))
      (refuse! "A page's title may not mix scripts in one word, such as Latin with Cyrillic. Write it in one script."))
    t))

(def ^:private no-page-fix
  " `cards` says which page each card is on; use that page's title as `place`.")

(def ^:private place-help "A place is {\"page\": \"a title\"}: the title of a page, such as {\"page\": \"Grants\"}. Pass it as `place`.")

(defn place-of
  "A place as a role or a client says it: {:title t} for a page named by
  its title, {:page n} for one named by its id, or a refusal."
  [x]
  (when-not (and (map? x) (= 1 (count x))) (refuse! place-help))
  (let [[k v] (first x)]
    (case (name k)
      "page" {:title (title! v)}
      "id" (if-let [n (parse-page-id v)]
             {:page n}
             (refuse! "A page's id is the one a client was sent, such as page-41. A role names a page by its title instead: {\"page\": \"Grants\"}."))
      (refuse! place-help))))

(defn- find-page [{:keys [pages]} {:keys [page title]}]
  (first (filter #(if page
                    (= page (:id %))
                    (= (normal title) (normal (get-in % [:title :text]))))
                 pages)))

(defn- index-of [xs x] (.indexOf ^java.util.List xs x))

(defn- live?
  "Whether card `id` is there and active, so it may be placed and drawn."
  [cards id]
  (let [c (get cards id)]
    (and (some? c) (cards/active? c))))

(defn- page-of-card [{:keys [pages]} card]
  (first (filter #(= card (:card %)) pages)))

;; --- deciding

(defn- shown?
  "Does the page hold a live card, so a client is shown it?"
  [cards page]
  (live? cards (:card page)))

(defn decide
  "What op `op` does to the placement, as [event-type data], nil when it
  would change nothing, or a refusal. `op` is {:op \"place\"|\"move\"|
  \"unplace\" :card :place :to}, with the place as a role or a client says
  it (place-of).

  place puts `card`, any active card, at `place`. A page holds one card,
  so a card already there goes back to the board, and a card that was on
  another page leaves it. move puts a page at position `to` among the
  pages: the page `place` names, or the page `card` is on. unplace takes
  `card` off `place` (or the page it is on), and with no card takes the
  whole page away. `cards` are the cards there are now."
  [places cards {:keys [op card place to]}]
  (when-not (ops op)
    (refuse! (str "A placement op is place, move or unplace, not " (pr-str op) ".")))
  (let [wanted (when (some? place) (place-of place))
        page (if wanted
               (find-page places wanted)
               (when (integer? card) (page-of-card places card)))
        place* (cond page {:kind "page" :page (:id page)}
                     wanted {:kind "page" :title (:title wanted)})
        to! (fn []
              (when-not (and (integer? to) (>= to 0))
                (refuse! (str op " needs `to`, a position from 0.")))
              to)]
    (case op
      "place"
      (do (when-not wanted (refuse! place-help))
          (when-not (integer? card) (refuse! "place needs a card, by number."))
          (when-not (live? cards card)
            (refuse! :not-found (str "There is no card " card " that can be placed: it is archived or there is"
                                     " no such number. Read `cards` for the numbers, and restore an archived card first.")))
          (cond
            (= card (:card page)) nil
            (and (not page)
                 (>= (- (count (filter #(shown? cards %) (:pages places)))
                        (if (some->> (page-of-card places card) (shown? cards)) 1 0))
                     max-pages))
            (refuse! :conflict (str "There are at most " max-pages " pages. Remove one first."))
            :else ["place/added" {:card card :place place*}]))

      "move"
      (do (when-not page (refuse! :not-found (str "There is no such page." (when-not (:page wanted) no-page-fix))))
          ;; `to` counts the pages a client is shown, after the board. A
          ;; page whose card is archived is not among them, so the
          ;; event records the place in the whole list, next to the page
          ;; that is to follow or precede it.
          (let [shown (mapv :id (filter #(shown? cards %) (:pages places)))
                others (filterv #(not= (:id page) %) shown)
                to (min (to!) (count others))
                whole (filterv #(not= (:id page) %) (mapv :id (:pages places)))
                at (cond (< to (count others)) (index-of whole (nth others to))
                         (seq others) (inc (index-of whole (peek others)))
                         :else (count whole))]
            (when (not= to (index-of shown (:id page)))
              ["place/moved" {:place place* :to at}])))

      "unplace"
      (do (when-not page (refuse! :not-found (str "There is no such page." (when-not (:page wanted) no-page-fix))))
          (when (and (integer? card) (not= card (:card page)))
            (refuse! :not-found "That card is not on that page. `cards` says which page it is on; name that page, or omit `place`."))
          ["place/removed" (cond-> {:place place*} (integer? card) (assoc :card card))]))))

;; --- folding

(defn- union [& colls] (vec (sort (distinct (apply concat colls)))))

(defn- move-to
  "xs with the item at index `from` moved to index `to`, kept in range."
  [xs from to]
  (let [x (nth xs from)
        others (vec (concat (subvec xs 0 from) (subvec xs (inc from))))
        to (min (max to 0) (count others))]
    (vec (concat (subvec others 0 to) [x] (subvec others to)))))

(defn- page-ref
  "The number of the page an event's place names: an existing page by
  its number or title, or for a title no page has, the event's own seq,
  the id of the page it makes. Nil for a number no page has."
  [places {:keys [page title]} n]
  (cond
    page (:id (find-page places {:page page}))
    (string? title) (or (:id (find-page places {:title title})) n)))

(defn- drop-page [places pid]
  (update places :pages (fn [ps] (filterv #(not= pid (:id %)) ps))))

(defn- added [places {n :seq :keys [labels data]}]
  (let [{:keys [card place]} data
        pid (page-ref places place n)]
    (if (or (nil? pid) (not (integer? card)))
      places
      (let [;; the card leaves any page it was on; a page it leaves is empty
            places (reduce drop-page places
                           (keep #(when (and (= card (:card %)) (not= pid (:id %))) (:id %)) (:pages places)))
            places (if (find-page places {:page pid})
                     places
                     (update places :pages conj {:id pid :title {:text (:title place) :labels (union labels) :rev n}}))]
        (update places :pages (fn [ps] (mapv #(if (= pid (:id %)) (assoc % :card card) %) ps)))))))

(defn- moved [places {n :seq :keys [data]}]
  (let [{:keys [place to]} data
        pid (page-ref places place n)]
    (if (or (nil? pid) (not (integer? to)))
      places
      (let [i (index-of (mapv :id (:pages places)) pid)]
        (if (neg? i) places (update places :pages move-to i to))))))

(defn- removed [places {n :seq :keys [data]}]
  (let [{:keys [card place]} data
        pid (page-ref places place n)
        page (when pid (find-page places {:page pid}))]
    (if (and page (or (not (integer? card)) (= card (:card page))))
      (drop-page places pid)
      places)))

(defn fold
  "The placement once a place event is folded in. An event that names
  what is not there changes nothing, so any sequence of events folds."
  [places {:keys [type] :as event}]
  (case type
    "place/added" (added places event)
    "place/moved" (moved places event)
    "place/removed" (removed places event)
    places))

;; --- the arrangement

(defn arrangement
  "The pages as a client draws them, in order: the board, then each page
  whose card is active among `cards`, as {:id :kind :title :cards} with
  the id of its card. A page is one slot, so :cards holds one id. The
  board's :cards are the active cards that are on no page, a page's
  archived card among them no more than any archived card is."
  [places cards]
  (let [pages (for [{:keys [id title card]} (:pages places)
                    :when (live? cards card)]
                {:id (page-id id) :kind "page" :title title :cards [card]})
        placed (set (mapcat :cards pages))
        on-board (vec (sort (filter #(and (cards/active? (get cards %)) (not (placed %))) (keys cards))))]
    (into [{:id board-id :kind "board" :title {:text "Board" :labels [] :rev 0} :cards on-board}] pages)))

(defn wire
  "The arrangement as a client is sent it: a list of {\"id\" \"kind\"
  \"title\" \"cards\"}, with \"owner\" on a page whose role is there to be
  told (relay.core/arrangement), and \"presses\" on one with a press
  waiting. A title is made safe as a card's text is,
  with \"outsider\" beside it when an outsider may have shaped it."
  [arrangement]
  (mapv (fn [{:keys [id kind title cards owner presses]}]
          (cond-> {"id" id "kind" kind
                   "title" {"text" (text/safe-text (:labels title) (:text title))
                            "outsider" (text/contaminated? (:labels title))}
                   "cards" (vec cards)}
            ;; The role a client talks to from under the page.
            owner (assoc "owner" owner)
            ;; relay's answer to what a press came to (relay#268): which
            ;; button, to whom, since when, and whether the owner has
            ;; taken it up. Absent when none waits.
            (seq presses) (assoc "presses" (mapv (fn [{:keys [card component to since state]}]
                                                   {"card" card "component" component "to" to
                                                    "since" (str since) "state" (name state)})
                                                 presses))))
        arrangement))
