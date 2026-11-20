(ns relay.firstrun-run
  "The shell of first run (relay.firstrun): it speaks the setup methods
  over ACP on stdin and stdout, and does what the pure half asks for,
  at the edges: the login keychain, the key check (a call to Anthropic),
  the files, and `brew services`. Each of those is a seam, one entry of an
  env map, so tests use stand-ins and never the real keychain, the real
  model or brew.

  The key is held only in the effect that carries it from the answer to
  the check to the keychain. It is never written to a file, a log, a
  trace or a message, and no error text here includes it."
  (:require [babashka.fs :as fs]
            [babashka.http-client :as http]
            [babashka.process :as p]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [relay.acp :as acp]
            [relay.core :as core]
            [relay.firstrun :as fr]
            [relay.harness.agentloop :as agentloop]
            [relay.inbound :as inbound]
            [relay.json :as strict]
            [relay.log :as log]
            [relay.setup :as setup]
            [relay.workspace :as workspace])
  (:import (java.nio.file Files OpenOption StandardOpenOption)
           (java.nio.file FileAlreadyExistsException)
           (java.time ZoneId)))

;; --- what relay can see

(defn home [] (System/getProperty "user.home"))

(defn config-state
  "The per-user config file `file` as the pure half reads it: {:state
  :absent|:readable|:unreadable :data}."
  [file]
  (cond
    (not (fs/exists? file)) {:state :absent}
    :else (try (let [c (edn/read-string (slurp (str file)))]
                 (if (map? c) {:state :readable :data (:data c)} {:state :unreadable}))
               (catch Exception _ {:state :unreadable}))))

(defn situation
  "What relay does when opened with `data` (--data, or nil) and the
  config file `config-file`: relay.firstrun/situation of what is on disk."
  [{:keys [data config-file]}]
  (fr/situation {:data data
                 ;; Never read when --data names the directory, as relay's
                 ;; other commands do not read it then.
                 :config (when-not data (config-state config-file))
                 :home (home)
                 :has-relay-edn? #(fs/exists? (fs/path % "relay.edn"))}))

(defn inspect-dir
  "What a path is, as relay.firstrun/dir-kinds says."
  [path]
  (let [p (fs/path path)]
    (cond
      (fs/regular-file? p) {:kind :file}
      (fs/directory? p) (cond
                          (fs/exists? (fs/path p "relay.edn")) {:kind :has-relay}
                          (fs/exists? (fs/path p "log")) {:kind :relay-data}
                          (not (fs/writable? p)) {:kind :unwritable}
                          (empty? (fs/list-dir p)) {:kind :empty}
                          :else {:kind :in-use})
      (fs/exists? p) {:kind :unwritable}
      :else (let [ancestor (loop [a (fs/parent p)] (cond (nil? a) nil (fs/exists? a) a :else (recur (fs/parent a))))]
              (if (and ancestor (fs/directory? ancestor) (fs/writable? ancestor))
                {:kind :creatable}
                {:kind :unwritable})))))

;; --- the real seams

(def ^:private anthropic-models-url "https://api.anthropic.com/v1/models?limit=1")

(defn check-key
  "Asks Anthropic whether the key works, with a request that lists models
  and costs nothing. The key goes only in a header of that one request, to
  that one address, which never follows a redirect. Returns {:ok true} or
  {:problem s}; the answer's body is never read into the message."
  [k]
  (try
    (let [client (http/client {:follow-redirects :never :connect-timeout 10000})
          r (http/request {:client client :uri anthropic-models-url :method :get :throw false :timeout 20000
                           :headers {"x-api-key" k "anthropic-version" "2023-06-01"}})
          status (:status r)]
      (cond
        (= 200 status) {:ok true}
        (#{401 403} status) {:rejected true :problem "Anthropic did not accept that key. Check it, and paste it again."}
        :else {:problem (str "Anthropic could not check the key just now (it answered " status
                             "). Press Enter to try again in a moment.")}))
    (catch Exception _
      {:problem "relay could not reach Anthropic. Check your internet connection, then paste the key again."})))

(defn- account
  "The keychain account the key is kept under: the user's name, as
  relay's own instructions say, or relay when it is odd."
  []
  (let [u (System/getProperty "user.name")]
    (if (and u (re-matches #"[A-Za-z0-9._-]{1,64}" u)) u "relay")))

(defn key-stored?
  "Whether the login keychain already holds relay's key item. Asks for
  the item only, never its value."
  []
  (try (zero? (:exit (p/shell {:out :string :err :string :continue true :in ""}
                              "security" "find-generic-password" "-s" "relay-anthropic")))
       (catch Exception _ false)))

(defn read-key!
  "Checks the key the keychain already holds, without keeping it: it is
  read and handed to `check` inside this call and goes nowhere else.
  Returns {:ok true}, {:rejected true} when Anthropic refuses it or the
  item cannot be read, or {:problem s} when the check could not be made."
  [check]
  (try
    (let [r (p/shell {:out :string :err :string :continue true :in ""}
                     "security" "find-generic-password" "-s" "relay-anthropic" "-w")
          k (str/trim (str (:out r)))]
      (if (and (zero? (:exit r)) (not (str/blank? k)))
        (select-keys (check k) [:ok :rejected :problem])
        {:rejected true}))
    (catch Exception _ {:problem "relay could not read the keychain just now. Press Enter to try again."})))

(defn store-key!
  "Keeps the key in the login keychain, as the item relay-anthropic that
  relay.edn's key command reads, and reads it back to be sure. It never
  replaces an item (no -U): first run stops before this when one exists,
  and an add that finds one fails. `security
  -i` takes the command on stdin, so the key is never in a process's
  arguments, where `ps` shows it. The key's characters are limited by
  relay.firstrun/key-problem, so it needs no quoting."
  [k]
  (try
    (let [add (p/process ["security" "-i"]
                         {:in (str "add-generic-password -a " (account) " -s relay-anthropic -w " k "\n")
                          :out :string :err :string})
          added (deref add 30000 ::timeout)
          _ (when (= ::timeout added) (p/destroy-tree add))
          back (p/shell {:out :string :err :string :continue true :in ""}
                        "security" "find-generic-password" "-s" "relay-anthropic" "-w")]
      (if (and (not= ::timeout added) (zero? (:exit added)) (zero? (:exit back)) (= k (str/trim (:out back))))
        {:ok true}
        {:problem "relay could not keep the key in your keychain. Nothing was written."}))
    (catch Exception _
      {:problem "relay could not keep the key in your keychain. Nothing was written."})))

(defn brew?
  "Whether Homebrew is there to run the background service."
  []
  (some? (fs/which "brew")))

(defn start-service!
  "Runs `brew services start relay`. Returns {:ok true} or {:problem s}."
  []
  (try
    (let [proc (p/process ["brew" "services" "start" "relay"] {:out :string :err :string :in ""})
          r (deref proc 120000 ::timeout)]
      (cond
        (= ::timeout r) (do (p/destroy-tree proc) {:problem "brew took too long"})
        (zero? (:exit r)) {:ok true}
        :else {:problem (str "brew services start relay failed with status " (:exit r))}))
    (catch Exception e {:problem (or (ex-message e) "brew could not run")})))

;; --- what a first run writes

(defn- write-new!
  "Writes `text` to a file that must not be there: the file system itself
  refuses when it is, so nothing already there is ever overwritten."
  [path text]
  (fs/create-dirs (fs/parent path))
  (Files/writeString (fs/path path) (str text)
                     (into-array OpenOption [StandardOpenOption/CREATE_NEW StandardOpenOption/WRITE])))

(defn add-starters!
  "Adds the steward, its daily-note skill and routine, and with the web
  the scout, to a log that has no roles yet, from the texts in setup/.
  Returns the lines to say."
  [dir web?]
  (let [sys (inbound/system dir)]
    (cond
      (seq (:roles (inbound/current-state sys))) []
      :else
      (if-let [texts (some-> (setup/repo-root) setup/starter-texts)]
        (do (doseq [c (setup/starter-commands texts web?)]
              (inbound/submit! sys (assoc c :actor core/operator)))
            [(str "Added your steward" (when web? " and a scout that searches the web")
                  ", and the steward's daily-note routine.")])
        ["relay could not find its setup/ texts, so it added no roles. Add your steward with"
         "  relay add steward --title Steward < setup/steward.md"]))))

(defn finish!
  "Writes what `plan` says (relay.firstrun/plan): the data directory with
  its relay.edn and log, the steward, and the config file when the plan has
  one, last, so that a run that failed earlier leaves nothing pointing at
  half a setup. Neither file is ever overwritten. Then, when `service?`,
  starts the background service. Returns {:ok true :service s} or
  {:problem s}."
  [{:keys [dir relay-edn config-edn]} service? config-file start-service]
  (try
    (write-new! (str (fs/path dir "relay.edn")) relay-edn)
    (log/init! dir)
    (add-starters! dir false)
    (when-not (seq (:roles (inbound/current-state (inbound/system dir))))
      (throw (ex-info "relay could not find its setup files, so it could not add your steward" {})))
    (when config-edn (write-new! config-file config-edn))
    {:ok true
     :service (when service?
                (let [r (start-service)] (if (:ok r) :started r)))}
    (catch FileAlreadyExistsException e
      {:problem (str "relay found a file it would have overwritten (" (.getMessage e) "), so it stopped.")})
    (catch Exception e
      {:problem (or (ex-message e) "relay could not write its files")})))

(defn real-env
  "The env of a real first run: the keychain, Anthropic, the file system
  and brew. `config-file` is where the per-user config goes."
  [config-file]
  {:check-key check-key
   :store-key! store-key!
   :key-stored? key-stored?
   :read-key #(read-key! check-key)
   :inspect-dir inspect-dir
   :finish! #(finish! %1 %2 config-file start-service!)
   :brew? (brew?)})

(def stand-in-key-prefix
  "The stand-in key check accepts exactly the keys that start so."
  "sk-test-")

(defn stand-in-env
  "The env of a first run in a test or a walk: no keychain, no call to
  Anthropic and no brew. A key is accepted when it starts with
  `stand-in-key-prefix`, and goes nowhere. Files are really written, to
  the directories the run was given, and the service is said to have
  started and was not. It needs `config-file`, a file of its own, so that
  a stand-in run can never touch the per-user config. `opts` {:key-stored?
  bool} makes the stand-in keychain hold a key already, and :stored-key-bad?
  makes Anthropic refuse that key."
  [config-file & [{:keys [key-stored? stored-key-bad?]}]]
  {:check-key (fn [k] (if (str/starts-with? k stand-in-key-prefix)
                        {:ok true}
                        {:problem "Anthropic did not accept that key. Check it, and paste it again."}))
   :store-key! (fn [_] {:ok true})
   :key-stored? (fn [] (boolean key-stored?))
   :read-key (fn [] (if stored-key-bad? {:rejected true} {:ok true}))
   :inspect-dir inspect-dir
   :finish! #(finish! %1 %2 config-file (fn [] {:ok true}))
   ;; The folder it suggests sits beside its own config file, never in the
   ;; real home: a walk that presses Enter on the suggestion stays in its
   ;; sandbox.
   :home (str (fs/parent (fs/absolutize config-file)))
   :agentloop "/nonexistent/agentloop"
   :relay-tui nil
   :brew? true})

;; --- running the steps

(defn- perform [env {:keys [effect] :as e}]
  (case effect
    :check-key ((:check-key env) (:key e))
    :store-key ((:store-key! env) (:key e))
    :read-key ((:read-key env))
    :inspect-dir ((:inspect-dir env) (:path e))
    :finish ((:finish! env) (:plan e) (:service? e))))

(defn answer
  "Applies an answer and every effect it leads to. Returns {:state :problem}."
  [env state step value]
  (loop [r (fr/submit state step value)]
    (if-let [e (:effect r)]
      ;; An effect that throws says so plainly and never prints the
      ;; exception: its data may hold the key.
      (recur (fr/settle (:state r) e
                        (try (perform env e)
                             (catch Throwable _ {:problem "relay hit a problem it did not expect. Nothing was written."}))))
      (select-keys r [:state :problem]))))

(defn context
  "The pure half's ctx for a situation of mode :setup."
  [env situation]
  (let [h (or (:home env) (home))]
    {:situation situation :home h
     :zone (str (ZoneId/systemDefault))
     :suggested (fr/suggest-dir h #(contains? #{:creatable :empty} (:kind (inspect-dir %))))
     :brew? (:brew? env)
     :key-stored? (when-let [f (:key-stored? env)] (f))
     :dir-kind (when-let [d (:dir situation)] (:kind ((:inspect-dir env) d)))
     ;; A stand-in run finds no real agentloop or relay-tui: nothing it sets up
     ;; can start a model.
     :agentloop (if (contains? env :agentloop)
                  (:agentloop env)
                  (some-> (agentloop/agentloop-bin {}) fs/absolutize str))
     :relay-tui (if (contains? env :relay-tui)
                  (:relay-tui env)
                  (some-> (setup/relay-tui-bin) fs/absolutize str))}))

;; --- the ACP loop

(def ^:private init-answer
  {"protocolVersion" 1
   "agentCapabilities" {}
   "agentInfo" {"name" "relay" "title" "relay" "version" "1"}
   "authMethods" []
   ;; Not relay/hub: there is no hub yet, and no role. A client that
   ;; knows relay/setup asks for the first screen.
   "_meta" {"relay/setup" 1}})

(defn- say! [^java.io.OutputStream out line]
  (.write out (.getBytes (str line "\n") "UTF-8"))
  (.flush out))

(defn serve!
  "Speaks first run on `in` and `out` until the client goes: initialize,
  `_relay/setup` (the screen now) and `_relay/setup/answer` ({step value}).
  Nothing else is answered. `first-state` is the state to begin in.
  Returns 0."
  [env first-state in out]
  (let [rdr (io/reader in :encoding "UTF-8")
        current (atom first-state)]
    (loop []
      (when-let [line (.readLine ^java.io.BufferedReader rdr)]
        (let [msg (acp/message line)
              id (get msg "id")
              params (let [p (get msg "params")] (if (map? p) p {}))
              reply (fn [x] (say! out (workspace/result-line id x)))
              refuse (fn [code text] (say! out (workspace/error-line id code text)))]
          (when (and (map? msg) (= :request (acp/kind msg)))
            (case (get msg "method")
              "initialize" (reply init-answer)
              "authenticate" (reply {})
              "_relay/setup" (reply (fr/screen @current nil))
              "_relay/setup/answer"
              (let [{:strs [step value]} params]
                (if-not (and (string? step) (string? value))
                  (refuse -32602 "_relay/setup/answer takes a step and a value, both text.")
                  (let [r (answer env @current step value)]
                    (reset! current (:state r))
                    (reply (fr/screen (:state r) (:problem r))))))
              (refuse -32601 "relay is not set up yet, so it answers only its setup.")))
          (recur))))
    0))
