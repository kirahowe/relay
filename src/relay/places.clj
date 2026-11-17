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
  `place/removed` takes a card from a place, or a whole page. Only
  surface cards (relay.cards) are placed. Whatever the events say, the
  arrangement names only live cards (active surfaces), each at most once
  per place, and drops a page that holds none: the events are a record
  of what was asked, and the arrangement is what is true now. The same
  events always fold to the same arrangement.

  The board is a page relay places itself: it is first in the
  arrangement, it has no events, and it holds the cards that are on no
  page. Nobody moves or removes it.

  Labels: a page's title is text a role wrote, so it keeps the labels of
  the event that wrote it, as a card's title does, and a client is sent
  it made safe with them."
  (:require [clojure.string :as str]
            [relay.cards :as cards]
            [relay.text :as text]))

(def empty-places "No page, nothing placed." {:pages [] :entries []})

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
  "A title as pages are told apart by it: trimmed, runs of space as one,
  lower case."
  [s]
  (str/lower-case (str/replace (str/trim (str s)) #"\s+" " ")))

(defn- title! [s]
  (let [t (str/replace (cards/line-text s "A page's title") #"\s+" " ")]
    (when (> (.codePointCount ^String t 0 (count t)) max-title)
      (refuse! (str "A page's title is at most " max-title " characters.")))
    t))

(def ^:private place-help "A place is {\"page\": \"a title\"}: the title of a page.")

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
             (refuse! "A page's id is the one a client was sent, such as page-41."))
      (refuse! place-help))))

(defn- find-page [{:keys [pages]} {:keys [page title]}]
  (first (filter #(if page
                    (= page (:id %))
                    (= (normal title) (normal (get-in % [:title :text]))))
                 pages)))

(defn- index-of [xs x] (.indexOf ^java.util.List xs x))

(defn- live? [cards id]
  (let [c (get cards id)]
    (and (some? c) (= "surface" (:kind c)) (cards/active? c))))

(defn- on-page? [entry pid] (= pid (get-in entry [:place :page])))

(defn- entries-of [{:keys [entries]} pid] (filterv #(on-page? % pid) entries))

;; --- deciding

(defn- shown?
  "Does the page hold a live surface, so a client is shown it?"
  [places cards page]
  (boolean (some #(live? cards (:card %)) (entries-of places (:id page)))))

(defn- page-of-card [places card]
  (when-let [e (first (filter #(= card (:card %)) (:entries places)))]
    (find-page places {:page (get-in e [:place :page])})))

(defn decide
  "What op `op` does to the placement, as [event-type data], nil when it
  would change nothing, or a refusal. `op` is {:op \"place\"|\"move\"|
  \"unplace\" :card :place :to}, with the place as a role or a client says
  it (place-of).

  place puts `card` at `place`; with `to` it also says where among the
  page's cards. move puts a page at position `to` among the pages: the
  page `place` names, or the page `card` is on. unplace takes `card` off
  `place` (or the page it is on), and with no card takes the whole page
  away. A page holds one screen for now, so placing a second screen on a
  page is refused. `cards` are the cards there are now."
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
              to)
        mine (when page (entries-of places (:id page)))]
    (case op
      "place"
      (do (when-not wanted (refuse! place-help))
          (when-not (integer? card) (refuse! "place needs a card, by number."))
          (when-not (live? cards card)
            (refuse! :not-found (str "There is no card " card " that can be placed. Only a screen a role"
                                     " lays out itself is placed, and not an archived one.")))
          (cond
            (some #(= card (:card %)) mine)
            (when (some? to) ["place/moved" {:place place* :card card :to (to!)}])
            (some #(live? cards (:card %)) mine)
            (refuse! :conflict (str "A page holds one screen, and \"" (get-in page [:title :text]) "\" has one."
                                    " Replace that screen's components, or use another title."))
            (and (not page) (>= (count (filter #(shown? places cards %) (:pages places))) max-pages))
            (refuse! :conflict (str "There are at most " max-pages " pages. Remove one first."))
            :else ["place/added" (cond-> {:card card :place place*} (some? to) (assoc :to (to!)))]))

      "move"
      (do (when-not page (refuse! :not-found "There is no such page."))
          ;; `to` counts the pages a client is shown, after the board. A
          ;; page whose surfaces are archived is not among them, so the
          ;; event records the place in the whole list, next to the page
          ;; that is to follow or precede it.
          (let [shown (mapv :id (filter #(shown? places cards %) (:pages places)))
                others (filterv #(not= (:id page) %) shown)
                to (min (to!) (count others))
                whole (filterv #(not= (:id page) %) (mapv :id (:pages places)))
                at (cond (< to (count others)) (index-of whole (nth others to))
                         (seq others) (inc (index-of whole (peek others)))
                         :else (count whole))]
            (when (not= to (index-of shown (:id page)))
              ["place/moved" {:place place* :to at}])))

      "unplace"
      (do (when-not page (refuse! :not-found "There is no such page."))
          (when (and (integer? card) (not-any? #(= card (:card %)) mine))
            (refuse! :not-found "That card is not on that page."))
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

(defn- added [places {n :seq :keys [labels data]}]
  (let [{:keys [card place to]} data
        pid (page-ref places place n)]
    (if (or (nil? pid) (not (integer? card)))
      places
      (let [places (if (find-page places {:page pid})
                     places
                     (update places :pages conj {:id pid :title {:text (:title place) :labels (union labels) :rev n}}))
            es (:entries places)
            mine (entries-of places pid)]
        (if (some #(= card (:card %)) mine)
          places
          (let [at (if (integer? to) (min (max to 0) (count mine)) (count mine))
                idx (cond (< at (count mine)) (index-of es (nth mine at))
                          (seq mine) (inc (index-of es (peek mine)))
                          :else (count es))
                entry {:card card :place {:kind "page" :page pid}}]
            (assoc places :entries (vec (concat (subvec es 0 idx) [entry] (subvec es idx))))))))))

(defn- moved [places {n :seq :keys [data]}]
  (let [{:keys [card place to]} data
        pid (page-ref places place n)]
    (cond
      (or (nil? pid) (not (integer? to))) places
      (integer? card)
      (let [es (:entries places)
            mine (entries-of places pid)
            i (index-of mine (first (filter #(= card (:card %)) mine)))]
        (if (neg? i)
          places
          (let [slots (keep-indexed (fn [k e] (when (on-page? e pid) k)) es)]
            (assoc places :entries (reduce (fn [acc [slot e]] (assoc acc slot e))
                                           es (map vector slots (move-to mine i to)))))))
      :else
      (let [i (index-of (mapv :id (:pages places)) pid)]
        (if (neg? i) places (update places :pages move-to i to))))))

(defn- removed [places {n :seq :keys [data]}]
  (let [{:keys [card place]} data
        pid (page-ref places place n)
        drop-page #(update % :pages (fn [ps] (filterv (fn [p] (not= pid (:id p))) ps)))]
    (cond
      (nil? pid) places
      (integer? card)
      (let [places (update places :entries
                           (fn [es] (filterv #(not (and (= card (:card %)) (on-page? % pid))) es)))]
        (if (seq (entries-of places pid)) places (drop-page places)))
      :else
      (-> places
          (update :entries (fn [es] (filterv #(not (on-page? % pid)) es)))
          drop-page))))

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
  that holds a live surface among `cards`, as {:id :kind :title :cards}
  with the id of its surface. A page holds one surface: when events leave
  it several live ones (a card archived and restored after another was
  placed), the newest placed is the page's and the rest go to the board. The board's :cards are the
  active cards that are on no page."
  [places cards]
  (let [pages (for [{:keys [id title]} (:pages places)
                    :let [ids (vec (take-last 1 (filter #(live? cards %) (map :card (entries-of places id)))))]
                    :when (seq ids)]
                {:id (page-id id) :kind "page" :title title :cards ids})
        placed (set (mapcat :cards pages))
        on-board (vec (sort (filter #(and (cards/active? (get cards %)) (not (placed %))) (keys cards))))]
    (into [{:id board-id :kind "board" :title {:text "Board" :labels [] :rev 0} :cards on-board}] pages)))

(defn wire
  "The arrangement as a client is sent it: a list of {\"id\" \"kind\"
  \"title\" \"cards\"}. A title is made safe as a card's text is, with
  \"outsider\" beside it when an outsider may have shaped it."
  [arrangement]
  (mapv (fn [{:keys [id kind title cards]}]
          {"id" id "kind" kind
           "title" {"text" (text/safe-text (:labels title) (:text title))
                    "outsider" (text/contaminated? (:labels title))}
           "cards" (vec cards)})
        arrangement))
