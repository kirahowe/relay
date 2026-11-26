(ns relay.settings-edit
  "Editing relay.edn's text in place, for /setup. Pure: text in, text out.

  relay.edn is Kira's own file, with her comments and the `;;` blocks
  relay init wrote, so an edit changes only the forms it names and leaves
  every other character where it was. It reads the file with rewrite-clj,
  which keeps whitespace and comments as nodes, and changes the children
  of the maps it touches.

  Only the Apple sources of :ingest are edited here (Calendar and
  Reminders on this Mac). A file whose shape the editor cannot edit
  without guessing (more than one source of a kind, a source written
  some way other than plain keys and values, reader tricks like #_ in the
  maps it would touch) is reported by `inspect` as :unsafe, with why,
  and `edit` refuses it. Those stay hand edits.

  An intended source is {:calendars [titles] or nil for every calendar
  :to role} for :calendar and {:lists [titles] :to role} for :reminders;
  nil, or absent, means no source of that kind."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [rewrite-clj.node :as n]
            [relay.text :as text]
            [rewrite-clj.parser :as p]))

(def kinds
  "The setting a source of each Apple kind is held under, its :kind, the
  key that names its titles, and the name a new one gets."
  {:calendar {:kind :apple-calendar :titles :calendars :name "mac-calendar"}
   :reminders {:kind :apple-reminders :titles :lists :name "mac-reminders"}})

;; --- text

(defn edn-string
  "A string as EDN text. A hidden character (relay.text/hidden?) is
  written as a \\uXXXX escape, so a calendar's title, which someone else
  may have written, puts no invisible character into relay.edn."
  [s]
  (let [sb (StringBuilder.)]
    (doseq [cp (.toArray (.codePoints ^String (pr-str (str s))))]
      (if (text/hidden? (long cp))
        (doseq [u (String. (Character/toChars cp))] (.append sb (format "\\u%04x" (int u))))
        (.appendCodePoint sb (int cp))))
    (str sb)))

(defn- edn-text [v]
  (cond (string? v) (edn-string v)
        (vector? v) (str "[" (str/join " " (map edn-text v)) "]")
        :else (pr-str v)))

;; --- nodes

(def ^:private plain-tags #{:token :map :vector :set :list})

(defn- blank? [node] (n/whitespace-or-comment? node))

(defn- sig-idxs [cs] (vec (keep-indexed (fn [i c] (when-not (blank? c) i)) cs)))

(defn- entries
  "The key/value pairs of a map's children, as [{:ki :vi :key}], or nil
  when they do not pair up or hold anything but plain forms."
  [cs]
  (let [sig (sig-idxs cs)]
    (when (and (even? (count sig)) (every? #(contains? plain-tags (n/tag (cs %))) sig))
      (vec (for [[ki vi] (partition 2 sig)]
             {:ki ki :vi vi :key (try (n/sexpr (cs ki)) (catch Exception _ ::other))})))))

(defn- ws? [node] (= :whitespace (n/tag node)))
(defn- nl? [node] (= :newline (n/tag node)))
(defn- comment-node? [node] (= :comment (n/tag node)))

(defn- newline-count [node] (count (filter #{\newline} (n/string node))))

(defn- remove-entry
  "The children without the entry, and the line it was on when it had one
  to itself."
  [cs {:keys [ki vi]}]
  (let [n (count cs)
        after (inc vi)
        a2 (if (and (< after n) (ws? (cs after))) (inc after) after)
        nl-after? (and (< a2 n) (nl? (cs a2)))
        b2 (if (and (pos? ki) (ws? (cs (dec ki)))) (dec ki) ki)
        line-start? (or (zero? b2) (nl? (cs (dec b2))) (comment-node? (cs (dec b2))))]
    (cond
      (and line-start? nl-after?)
      (let [k (newline-count (cs a2))]
        (vec (concat (take b2 cs) (when (> k 1) [(n/newlines (dec k))]) (drop (inc a2) cs))))
      ;; Last thing in the map: its leading space goes with it.
      (and (>= a2 n) (< b2 ki))
      (vec (concat (take b2 cs) (drop a2 cs)))
      :else (vec (concat (take ki cs) (drop a2 cs))))))

(defn- multi-line? [cs] (boolean (some #(or (nl? %) (comment-node? %)) cs)))

(defn- indent-of
  "The indent the lines of a map's children start with, or `fallback`."
  [cs fallback]
  (or (first (for [i (range 1 (count cs))
                   :let [prev (cs (dec i)) c (cs i)]
                   :when (and (ws? c) (or (nl? prev) (comment-node? prev)))]
               (n/string c)))
      fallback))

(defn- add-entry
  "The children with a key and value added after the last form or comment.
  A map written over several lines gets the entry on a line of its own,
  indented like its others (`indent` when it has none)."
  [cs key-node val-node indent]
  (let [sig (sig-idxs cs)
        ;; after the last form or comment, before the trailing space
        p (let [last-i (last (keep-indexed (fn [i c] (when-not (or (ws? c) (nl? c)) i)) cs))]
            (if last-i (inc last-i) 0))
        before (when (pos? p) (cs (dec p)))
        ind (indent-of cs indent)
        entry [key-node (n/whitespace-node " ") val-node]
        ins (cond
              (and before (comment-node? before))
              (concat [(n/whitespace-node ind)] entry (when-not (and (< p (count cs)) (nl? (cs p))) [(n/newlines 1)]))
              (and before (multi-line? cs)) (concat [(n/newlines 1) (n/whitespace-node ind)] entry)
              before (concat [(n/whitespace-node " ")] entry)
              (multi-line? cs) (concat [(n/newlines 1) (n/whitespace-node ind)] entry)
              :else entry)]
    (when (and (seq sig) (nil? before)) (throw (ex-info "unreachable" {})))
    (vec (concat (take p cs) ins (drop p cs)))))

(defn- with-children [node cs] (n/replace-children node cs))

;; --- finding the parts

(defn- root-map-index
  "The index, among the forms' children, of the one map, or nil."
  [cs]
  (let [sig (sig-idxs cs)]
    (when (and (= 1 (count sig)) (= :map (n/tag (cs (first sig))))) (first sig))))

(defn- find-entry [es k] (first (filter #(= k (:key %)) es)))

(defn- parse [text]
  (try (let [data (edn/read-string text)
             forms (p/parse-string-all text)]
         (when (map? data) forms))
       (catch Exception _ nil)))

(defn- apple-kind
  "Which Apple kind a source's data is, :calendar or :reminders, or nil."
  [src]
  (when (map? src)
    (case (:kind src) :apple-calendar :calendar :apple-reminders :reminders nil)))

(defn- titles? [v] (and (vector? v) (every? string? v)))

(defn- source-problem [kind src]
  (let [t (get-in kinds [kind :titles])]
    (cond
      (not (string? (:to src))) "a source has no :to that is a role name"
      (and (contains? src t) (not (titles? (get src t)))) (str "a source has " t " that is not a vector of titles")
      :else nil)))

(defn- ingest-problem
  "Why the :ingest map's children cannot be edited, or nil; else
  {:data :entries}. `inode` is the :ingest map node."
  [inode]
  (let [ics (vec (n/children inode))
        ies (entries ics)]
    (cond
      (nil? ies) {:unsafe ":ingest has a form this screen does not edit (such as #_)"}
      (not-every? #(string? (:key %)) ies) {:unsafe ":ingest has a source whose name is not a string"}
      :else
      (let [data (edn/read-string (n/string inode))
            kind-of (fn [e] (apple-kind (get data (:key e))))
            mine (filter kind-of ies)
            many (some (fn [k] (when (> (count (filter #(= k (kind-of %)) ies)) 1) k)) [:calendar :reminders])]
        (cond
          many {:unsafe (str "relay.edn has more than one " (name many) " source")}
          :else
          (or (some (fn [e]
                      (or (when-let [why (source-problem (kind-of e) (get data (:key e)))] {:unsafe why})
                          (let [snode (ics (:vi e))]
                            (when (or (not= :map (n/tag snode)) (nil? (entries (vec (n/children snode)))))
                              {:unsafe "an Apple source is written in a way this screen does not edit"}))))
                    mine)
              {:data data :entries ies}))))))

(defn inspect
  "What relay.edn's text says about the Apple sources: {:ok {:calendar s
  :reminders s}} with each source's data plus :name (nil for none), or
  {:unsafe why} when the editor cannot edit the file without guessing."
  [text]
  (if-let [forms (parse text)]
    (let [fcs (vec (n/children forms))
          ri (root-map-index fcs)
          rcs (when ri (vec (n/children (fcs ri))))
          res (when ri (entries rcs))
          ing (when res (find-entry res :ingest))]
      (cond
        (not ri) {:unsafe "relay.edn is not one map"}
        (not res) {:unsafe "relay.edn has a form in its top map that this screen does not edit (such as #_)"}
        (not ing) {:ok {:calendar nil :reminders nil}}
        (not= :map (n/tag (rcs (:vi ing)))) {:unsafe ":ingest is not written as a plain map"}
        :else
        (let [r (ingest-problem (rcs (:vi ing)))]
          (if (:unsafe r)
            r
            {:ok (into {} (for [k [:calendar :reminders]]
                            [k (some (fn [[nm s]] (when (= k (apple-kind s)) (assoc s :name nm))) (sort-by key (:data r)))]))}))))
    {:unsafe "relay.edn is not a map relay can read"}))

;; --- the edit

(defn- source-text
  "A new source as one line of EDN."
  [kind {:keys [to] :as want}]
  (let [{k :kind t :titles} (get kinds kind)
        titles (get want t)]
    (str "{:kind " k
         (when titles (str " " t " " (edn-text (vec titles))))
         " :to " (edn-text to) "}")))

(defn- set-vector
  "A vector node's children made to hold exactly the strings `wanted`, in
  place: elements not wanted are removed, new ones are added at the end,
  and every comment and the layout around the survivors stay."
  [cs wanted indent]
  (let [want (distinct wanted)
        drop-idx (fn [cs]
                   (first (for [i (range (count cs))
                                :let [c (cs i)]
                                :when (and (not (blank? c)) (not (some #{(n/sexpr c)} want)))]
                            i)))
        pruned (loop [cs cs] (if-let [i (drop-idx cs)] (recur (remove-entry cs {:ki i :vi i})) cs))
        have (set (map #(n/sexpr (pruned %)) (sig-idxs pruned)))]
    (reduce (fn [cs t]
              (let [last-i (last (keep-indexed (fn [i c] (when-not (or (ws? c) (nl? c)) i)) cs))
                    p (if last-i (inc last-i) 0)
                    before (when (pos? p) (cs (dec p)))
                    ind (indent-of cs indent)
                    el (p/parse-string (edn-text t))
                    ins (cond (nil? before) [el]
                              (comment-node? before) [(n/whitespace-node ind) el]
                              (multi-line? cs) [(n/newlines 1) (n/whitespace-node ind) el]
                              :else [(n/whitespace-node " ") el])]
                (vec (concat (take p cs) ins (drop p cs)))))
            pruned (remove have want))))

(defn- set-key
  "A source map's children with `k` set to the EDN text of `v`, or
  removed when `v` is nil. A value already equal stays as written."
  [cs k v]
  (let [es (entries cs)
        e (find-entry es k)]
    (cond
      (and e (nil? v)) (remove-entry cs e)
      (and e (= v (n/sexpr (cs (:vi e))))) cs
      (and e (vector? v) (= :vector (n/tag (cs (:vi e)))))
      (let [vn (cs (:vi e))]
        (assoc cs (:vi e) (with-children vn (set-vector (vec (n/children vn)) v " "))))
      e (assoc cs (:vi e) (p/parse-string (edn-text v)))
      (nil? v) cs
      :else (add-entry cs (n/keyword-node k) (p/parse-string (edn-text v)) " "))))

(defn- free-name [taken base]
  (first (remove taken (cons base (map #(str base "-" %) (iterate inc 2))))))

(defn- apply-kind
  "The :ingest map's children with the Apple source of `kind` made to be
  `want` (nil: none)."
  [cs kind want]
  (let [es (entries cs)
        data (edn/read-string (n/string (n/map-node cs)))
        mine (filter #(= kind (apple-kind (get data (:key %)))) es)]
    (cond
      (nil? want) (reduce (fn [cs e] (remove-entry cs (find-entry (entries cs) (:key e)))) cs mine)
      (seq mine)
      (let [e (first mine)
            snode (cs (:vi e))
            t (get-in kinds [kind :titles])
            scs (-> (vec (n/children snode))
                    (set-key :to (:to want))
                    (set-key t (get want t)))]
        (assoc cs (:vi e) (with-children snode scs)))
      :else
      (let [nm (free-name (set (map :key es)) (get-in kinds [kind :name]))]
        (add-entry cs (p/parse-string (edn-text nm)) (p/parse-string (source-text kind want)) "  ")))))

(defn edit
  "relay.edn's text with its Apple sources made to be `want`,
  {:calendar s :reminders s}, changing nothing else. Throws an ex-info
  with :unsafe when `inspect` says the file cannot be edited."
  [text want]
  (let [{:keys [unsafe]} (inspect text)]
    (when unsafe (throw (ex-info (str "relay cannot edit this relay.edn: " unsafe) {:unsafe unsafe})))
    (let [forms (parse text)
          fcs (vec (n/children forms))
          ri (root-map-index fcs)
          root (fcs ri)
          rcs (vec (n/children root))
          res (entries rcs)
          ing (find-entry res :ingest)
          wants (for [k [:calendar :reminders] :when (get want k)] k)
          root-indent (or (when ing (indent-of (subvec rcs 0 (inc (:ki ing))) nil)) (indent-of rcs " "))
          rcs' (cond
                 ing
                 (let [inode (rcs (:vi ing))
                       ics (reduce (fn [cs k] (apply-kind cs k (get want k))) (vec (n/children inode)) [:calendar :reminders])]
                   (assoc rcs (:vi ing) (with-children inode ics)))
                 (seq wants)
                 ;; A new section is written over lines, like relay init's.
                 (let [ind (str root-indent " ")
                       ics (vec (mapcat (fn [k] (let [nm (get-in kinds [k :name])]
                                                  [(n/newlines 1) (n/whitespace-node ind) (p/parse-string (edn-text nm))
                                                   (n/whitespace-node " ") (p/parse-string (source-text k (get want k)))]))
                                        wants))]
                   (add-entry rcs (n/keyword-node :ingest) (n/map-node ics) root-indent))
                 :else rcs)]
      (n/string (with-children forms (assoc fcs ri (with-children root rcs')))))))
