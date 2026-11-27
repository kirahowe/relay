(ns relay.walk-runner
  "`bb walk`: runs relay's walks (walks/*.edn) through the whole stack, with
  factory's walk driver (factory/skill/bb/WALKS.md):

    bb walk [--relay-tui-dir DIR] [--agentloop-dir DIR] [--factory-dir DIR]
            [--budget-s N] [WALK.edn ...]

  For each walk it makes a temporary directory with staging data in it
  (relay.staging, never the operator's), starts the mock Anthropic on a
  free port with the staging harness pointed at it, and hands the driver
  the walk with these vars filled in:

    {relay}      this checkout's bin/relay
    {data}       the staging data directory
    {relay-tui}  relay-tui, built from --relay-tui-dir for this run
    {model-log}  the file the mock writes a line to for each request
    {run-dir}    a directory for relay's service socket, in the temp dir
    {no-config}  a config file that does not exist, in the temp dir

  Each line of {model-log} is `<who> <JSON string>`: who the request is for
  (the role id relay's system prompt names, `naming` for the request that
  names a conversation, else `other`) and the text of its last user
  message. The mock answers a role with `reply` and the naming request
  with `title`.

  The walk starts relay-tui itself, with its own --state-dir, rather than
  through the dashboard (`relay --data X`), which would start relay-tui
  without one. When a walk ends, any process whose command line still
  holds its temp directory fails it. A missing driver fails the run."
  (:refer-clojure :exclude [run!])
  (:require [babashka.fs :as fs]
            [babashka.process :as p]
            [cheshire.core :as json]
            [clojure.string :as str]
            [relay.mock-anthropic :as mock]
            [relay.scenario :as scenario]
            [relay.scenario-runner :as runner]
            [relay.staging :as staging]
            [relay.thread-files :as thread-files]))

(def usage
  "usage: bb walk [--relay-tui-dir DIR] [--agentloop-dir DIR] [--factory-dir DIR] [--budget-s N] [WALK.edn ...]")

(def walk-dir "walks")

(def reply "What the mock model answers a role's request with."
  "reply from the mock model")

(def title
  "What it answers the request that names a conversation with: not the
  reply, so a walk that waits for the reply cannot be passed by the
  conversation's name."
  "Mock conversation title")

;; --- pure parts

(def ^:private flags #{"--relay-tui-dir" "--agentloop-dir" "--factory-dir" "--budget-s"})

(defn parse-args
  "Options from the command line, or {:error msg}. Directories default to
  the siblings of `root`; :files to nil, meaning every walk in walks/."
  [args root]
  (let [sib #(str (fs/normalize (fs/absolutize (fs/path root ".." %))))]
    (loop [[a & more] args
           opts {:relay-tui-dir (sib "relay-tui") :agentloop-dir (sib "agentloop")
                 :factory-dir (sib "factory") :budget-s nil :files []}]
      (cond
        (nil? a) (update opts :files not-empty)
        (flags a) (cond
                    (empty? more) {:error (str a " needs a value")}
                    (= "--budget-s" a) (if-let [n (parse-long (first more))]
                                         (if (pos? n)
                                           (recur (next more) (assoc opts :budget-s n))
                                           {:error "--budget-s needs a positive number of seconds"})
                                         {:error "--budget-s needs a positive number of seconds"})
                    :else (recur (next more) (assoc opts (keyword (subs a 2))
                                                    (str (fs/normalize (fs/absolutize (first more)))))))
        (str/starts-with? a "-") {:error (str "unknown argument " a)}
        :else (recur more (update opts :files conj a))))))

(defn- system-text [body]
  (if (string? (:system body))
    (:system body)
    (str/join "\n" (keep :text (:system body)))))

(defn last-user-text
  "The text of a Messages request's last user message: its text blocks,
  one after another. Tool results and images are not text."
  [body]
  (let [m (last (filter #(= "user" (:role %)) (:messages body)))
        c (:content m)]
    (if (string? c)
      c
      (str/join "\n" (keep #(when (= "text" (:type %)) (:text %)) c)))))

(defn requester
  "Who a request is for: the role relay's system prompt names, \"naming\"
  for the request that names a conversation, else \"other\"."
  [body]
  (cond
    (= thread-files/naming-instructions (str/trim (system-text body))) "naming"
    (scenario/role-of body) (scenario/role-of body)
    :else "other"))

(defn log-line
  "The model log's line for a request, with its newline."
  [body]
  (str (requester body) " " (json/generate-string (last-user-text body)) "\n"))

(defn survivors
  "The lines of `ps` output (pid and command) that mention any of `paths`,
  leaving out `self`'s pid."
  [ps-out paths self]
  (vec (for [line (str/split-lines ps-out)
             :let [t (str/trim line)
                   pid (first (str/split t #"\s+" 2))]
             :when (and (not= (str self) pid)
                        (some #(str/includes? t %) paths))]
         t)))

;; --- the edges

(defn- fail!
  "Stops the run: run! prints the message and exits 1."
  [msg]
  (throw (ex-info msg {::fail true})))

(defn- load-driver!
  "Loads factory's walk driver, or fails the run (decision 5: never a skip)."
  [factory-dir]
  (let [f (fs/path factory-dir "skill" "bb" "walk.clj")]
    (when-not (fs/exists? f)
      (fail! (str "the walk driver is not at " f ". Check out factory next to relay, or pass --factory-dir.")))
    (load-file (str f))
    (requiring-resolve 'walk/run-walk!)))

(defn- build-relay-tui!
  "Builds relay-tui from its checkout into `out-dir`. Returns its path."
  [tui-dir out-dir]
  (when-not (fs/exists? (fs/path tui-dir "cmd" "relay-tui"))
    (fail! (str "no relay-tui checkout at " tui-dir ". Pass --relay-tui-dir.")))
  (let [bin (str (fs/path out-dir "relay-tui"))
        r (p/shell {:dir tui-dir :out :string :err :string :continue true}
                   "go" "build" "-o" bin "./cmd/relay-tui")]
    (when-not (zero? (:exit r))
      (fail! (str "relay-tui did not build in " tui-dir ":\n" (:out r) (:err r))))
    bin))

(defn- ps-lines []
  (:out (p/shell {:out :string :err :string :continue true} "ps" "-axww" "-o" "pid=,command=")))

(defn- left-running
  "What is still running from a walk, after waiting up to `wait-ms` for it
  to end on its own."
  [paths wait-ms]
  (let [self (.pid (java.lang.ProcessHandle/current))
        deadline (+ (System/currentTimeMillis) wait-ms)]
    (loop []
      (let [left (survivors (ps-lines) paths self)]
        (if (and (seq left) (< (System/currentTimeMillis) deadline))
          (do (Thread/sleep 200) (recur))
          left)))))

(defn- model-responder [log-file]
  (let [lock (Object.)]
    (fn [body]
      (locking lock (spit log-file (log-line body) :append true))
      {:text (if (= "naming" (requester body)) title reply)})))

(defn- run-one!
  "Sets up the stack for one walk file, runs it, and checks that it left
  nothing running. Returns the driver's result."
  [run-walk! file {:keys [agentloop-bin relay-tui-bin root]}]
  (let [tmp (str (fs/real-path (fs/create-temp-dir {:prefix "relay-walk-"})))
        data (str (fs/path tmp "data"))
        model-log (str (fs/path tmp "model.log"))
        server (atom nil)
        load-walk (requiring-resolve 'walk/load-walk)
        result (atom nil)]
    (try
      (spit model-log "")
      (staging/init! {:dir data :check? false :repo-root root})
      (reset! server (mock/start! (model-responder model-log)))
      (runner/use-mock! data (:url @server) agentloop-bin)
      (fs/create-dirs (fs/path tmp "run"))
      (let [w (try (load-walk file) (catch Exception e e))]
        (reset! result
                (if (instance? Exception w)
                  (let [r {:check "setup" :doc "" :ok? false :why (ex-message w)}]
                    (println (str "FAIL " (fs/file-name file) "/setup: " (ex-message w)))
                    {:walk (str (fs/file-name file)) :ok? false :setup r :checks [] :ms 0})
                  (run-walk! w {:root root
                                :vars {"relay" (str (fs/path root "bin" "relay"))
                                       "data" data
                                       "relay-tui" relay-tui-bin
                                       "model-log" model-log
                                       "run-dir" (str (fs/path tmp "run"))
                                       "no-config" (str (fs/path tmp "no-config.edn"))}}))))
      (let [left (left-running (remove nil? [tmp (:tmp @result)]) 10000)]
        (when (seq left)
          (println (str "FAIL " (:walk @result) "/cleanup: still running after the walk ended:"))
          (doseq [l left] (println (str "  " l)))
          (swap! result assoc :ok? false)))
      @result
      (finally
        (when-let [s @server] ((:stop s)))
        (fs/delete-tree tmp)))))

(defn run!
  "bb walk. Exits 0 only if every walk passed, within the budget when one
  is given."
  [args]
  (let [root (str (fs/canonicalize "."))
        {:keys [error relay-tui-dir agentloop-dir factory-dir budget-s files]} (parse-args args root)]
    (when error
      (binding [*out* *err*] (println (str "bb walk: " error)) (println usage))
      (System/exit 2))
    (let [build-dir (str (fs/create-temp-dir {:prefix "relay-walk-build-"}))
          ok? (try
                (let [run-walk! (load-driver! factory-dir)
                      report! (requiring-resolve 'walk/report!)
                      files (or files (sort (map str (fs/glob walk-dir "*.edn"))))
                      agentloop-bin (str (fs/path agentloop-dir "bin" "agentloop"))
                      _ (when-not (fs/executable? agentloop-bin)
                          (fail! (str "agentloop is not built at " agentloop-bin
                                      ". Build it with make -C " agentloop-dir " build.")))
                      _ (when (empty? files) (fail! (str "no walks in " walk-dir "/")))
                      t0 (System/currentTimeMillis)
                      relay-tui-bin (build-relay-tui! relay-tui-dir build-dir)
                      results (mapv (fn [f]
                                      (println (str "== " f))
                                      (run-one! run-walk! f {:agentloop-bin agentloop-bin
                                                             :relay-tui-bin relay-tui-bin :root root}))
                                    files)]
                  (report! results {:budget-s budget-s :elapsed-ms (- (System/currentTimeMillis) t0)}))
                (catch clojure.lang.ExceptionInfo e
                  (if (::fail (ex-data e))
                    (do (binding [*out* *err*] (println (str "bb walk: " (ex-message e)))) false)
                    (throw e)))
                (finally (fs/delete-tree build-dir)))]
      (System/exit (if ok? 0 1)))))
