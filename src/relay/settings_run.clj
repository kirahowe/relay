(ns relay.settings-run
  "The shell of /setup (relay.settings): it does what the pure half asks
  for, at the edges: reading relay.edn, asking macOS and EventKit, and
  writing relay.edn. Each edge is one entry of an env map, so a test uses
  stand-ins and never the real EventKit, and writes only to the directory
  it was given.

  The write is the one thing here that changes anything. It lands only
  when relay.edn's text still hashes to what the review saw, so a hand
  edit made meanwhile is never overwritten. It is atomic: the new text
  goes to a temporary file in the same directory, with the old file's
  permissions, and is renamed over relay.edn. The new text is checked
  with relay's whole loading (config/config-from-text) before anything is
  written, so relay.edn never holds a setting relay would refuse."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [relay.config :as config]
            [relay.eventkit-run :as eventkit-run]
            [relay.settings :as settings]))

(defn- relay-edn [data-dir] (str (fs/path data-dir "relay.edn")))

(defn read-config
  "relay.edn's text and its hash, or {:problem s}."
  [data-dir]
  (try (let [text (slurp (relay-edn data-dir))]
         {:text text :hash (settings/text-hash text)})
       (catch Exception _ {:problem "relay could not read relay.edn."})))

(defn write-atomically!
  "Replaces `path` with `text`, through a temporary file beside it, with
  the old file's permissions. The old file stays whole until the rename."
  [path text]
  (let [dir (fs/parent path)
        tmp (fs/create-temp-file {:dir dir :prefix ".relay.edn-" :suffix ".tmp"})]
    (try
      (spit (str tmp) text)
      (when (fs/exists? path) (fs/set-posix-file-permissions tmp (fs/posix-file-permissions path)))
      (fs/move tmp path {:replace-existing true :atomic-move true})
      (catch Throwable t
        (fs/delete-if-exists tmp)
        (throw t)))))

(defn- eventkit
  "Runs the eventkit tool, returning its object, or {::error s}."
  [bin argv timeout]
  (try (eventkit-run/run! (if bin (str (fs/expand-home bin)) (eventkit-run/default-bin)) argv timeout)
       (catch Exception e {::error (or (ex-message e) "eventkit failed")})))

(defn titles-of [r k]
  (vec (keep :title (get r k))))

(defn- do-access [env bin]
  ;; The tool asks macOS itself, and waits for the answer: a long limit,
  ;; since the question is waiting on a person.
  (let [r ((:eventkit env) bin ["access"] 120)]
    (if (::error r) {:error (::error r)} (select-keys r [:calendar :reminders]))))

(defn- do-choices [env bin]
  (let [c ((:eventkit env) bin ["calendars"] 60)
        l ((:eventkit env) bin ["lists"] 60)]
    (cond
      (::error c) {:problem (::error c)}
      (::error l) {:problem (::error l)}
      :else {:calendars (titles-of c :calendars) :lists (titles-of l :lists)})))

(defn- do-load [env]
  (let [r ((:read-config env))]
    (if (:problem r)
      r
      (assoc r :roles ((:roles env)) :main-role ((:main-role env))))))

(defn- do-apply
  "Writes the reviewed text when relay.edn is still what was reviewed."
  [env {:keys [text expect-hash]}]
  (let [now ((:read-config env))]
    (cond
      (:problem now) now
      (not= expect-hash (:hash now)) {:stale true :load (do-load env)}
      :else
      (if-let [why ((:validate env) text)]
        {:problem (str "relay would not accept that change: " why)}
        (try ((:write! env) text)
             (let [r ((:reload! env))]
               (cond-> {:ok true :hash (settings/text-hash text)}
                 (:problem r) (assoc :reload-problem (:problem r))))
             (catch Exception _ {:problem "relay could not write relay.edn. Nothing was changed."}))))))

(defn perform
  "Carries out one effect of relay.settings. Returns its result, as
  relay.settings/settle takes it. An effect that throws is a plain
  problem, never a stack trace."
  [env {:keys [effect] :as e}]
  (try
    (case effect
      :load (do-load env)
      :check (if-let [why ((:validate env) (:text e))] {:problem why} {})
      :access (do-access env (:bin e))
      :choices (do-choices env (:bin e))
      :apply (do-apply env e))
    (catch Throwable _
      (case effect
        :load {:problem "relay could not read its settings."}
        :check {:problem "relay could not check that change."}
        :access {:error "relay could not ask macOS."}
        :choices {:problem "relay could not read your calendars and reminder lists."}
        :apply {:problem "relay could not apply that change. Nothing was changed."}))))

(defn answer
  "Applies an answer and every effect it leads to, as relay.firstrun-run/
  answer does. Returns {:state :problem}."
  [env state step value]
  (loop [r (settings/submit state step value)]
    (if-let [e (:effect r)]
      (let [r' (settings/settle (:state r) e (perform env e))]
        (recur (cond-> r' (and (:problem r) (not (:problem r'))) (assoc :problem (:problem r)))))
      (select-keys r [:state :problem]))))

(defn real-env
  "The env of the running relay: its data directory's relay.edn, the roles
  as `roles-fn` gives them, the real EventKit tool, and `reload!`, which
  makes the service read relay.edn at once."
  [{:keys [data-dir roles main-role reload!]}]
  {:read-config #(read-config data-dir)
   :roles roles
   :main-role main-role
   :eventkit eventkit
   :validate (fn [text] (try (config/config-from-text data-dir text) nil
                             (catch Exception e (or (ex-message e) "it does not load"))))
   :write! #(write-atomically! (relay-edn data-dir) %)
   :reload! reload!})

(defn stand-in-env
  "The env of a test: the files are real, in `data-dir`, and EventKit is
  `ek`, a function of [bin argv timeout] returning what the tool would
  print, or {:relay.settings-run/error s}. Nothing reaches macOS."
  [{:keys [data-dir roles main-role ek reload!] :or {reload! (fn [] {:ok true}) main-role (constantly "steward")}}]
  (assoc (real-env {:data-dir data-dir :roles roles :main-role main-role :reload! reload!})
         :eventkit ek))
