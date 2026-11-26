(ns relay.live-config
  "relay serve's view of relay.edn, kept current. The service used to read
  the file once, when it started, so a change needed a restart. Now
  everything that runs inside it asks `current` for the config, which
  looks at the file's modification time and size (one stat) and reads it
  again when they changed. /setup calls `reload!` right after it writes,
  so its change does not wait on a clock tick.

  A file that does not load (half edited by hand, say) never replaces the
  config in use: the service keeps the last good one and says so once on
  stderr. The next change to the file is tried again. `relay tick` reads
  the file itself each round and alerts about a broken one."
  (:require [babashka.fs :as fs]
            [relay.config :as config]))

(defn- stamp
  "What identifies relay.edn as it is now: [modified-millis size], or nil
  when there is no file."
  [data-dir]
  (let [f (fs/path data-dir "relay.edn")]
    (try (when (fs/exists? f) [(.toMillis (fs/last-modified-time f)) (fs/size f)])
         (catch Exception _ nil))))

(defn open
  "A box for a system's config, as it is now."
  [{:keys [data-dir config]}]
  (atom {:config config :stamp (stamp data-dir)}))

(defn- load!
  "Reads relay.edn into the box. Returns {:ok true} or {:problem s},
  leaving the last good config in place when it will not load."
  [box data-dir s]
  (try (let [c (config/load-config data-dir)]
         (swap! box assoc :config c :stamp s)
         {:ok true})
       (catch Exception e
         (let [why (or (ex-message e) (str (class e)))]
           ;; Told once per change: the stamp is kept, so the next look
           ;; finds nothing new until the file changes again.
           (when (not= s (:stamp @box))
             (binding [*out* *err*]
               (println "relay serve kept the settings it had: relay.edn does not load now." why)))
           (swap! box assoc :stamp s)
           {:problem why}))))

(defn current
  "The config to use now: the box's, after reading relay.edn again if it
  changed."
  [box data-dir]
  (let [s (stamp data-dir)]
    (when (not= s (:stamp @box))
      (locking box
        (when (not= s (:stamp @box)) (load! box data-dir s))))
    (:config @box)))

(defn reload!
  "Reads relay.edn now, whatever its stamp. Returns {:ok true} or
  {:problem s}; on a problem the config in use stays."
  [box data-dir]
  (locking box
    (let [s (stamp data-dir)]
      (swap! box assoc :stamp nil)
      (load! box data-dir s))))
