(ns relay.settings-hub-test
  "/setup through the hub: the two methods on a client's connection, what
  they refuse, and that no role can reach them. The shell's effects are
  carried out here with relay.settings-run's stand-in env."
  (:require [babashka.fs :as fs]
            [cheshire.core :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [relay.hub :as hub]
            [relay.config]
            [relay.live-config :as live-config]
            [relay.settings-edit]
            [relay.settings-run :as run]
            [relay.setup :as setup]))

(def ^:private rendered
  (setup/render {:timezone "UTC"
                 :harnesses {:agentloop {:provider "anthropic" :model "m" :effort "low" :api-key-command ["k"]}}
                 :messages {:channels {} :routes []} :client ["relay-tui"]}
                "/tmp/webtool.json"))

(def ^:private roles
  [{:id "steward" :title "Steward" :labels [] :public? false}])

(defn- line [m] (json/generate-string m))
(defn- req [id method params] (line {:jsonrpc "2.0" :id id :method method :params params}))
(defn- parse [l] (json/parse-string l))

(defn- feed!
  "Gives the hub an event and carries out what it leads to."
  [w event]
  (let [h (hub/drive (:hub @w) event (:perform @w))]
    (swap! w assoc :hub h)))

(defn- world
  "A hub with one connection (1), driven the way relay.serve drives it,
  with the :settings effect carried out at once with `env` (nil: never
  answered, as when macOS is still asking). Returns an atom of {:hub
  :lines :effects :perform}."
  [env]
  (let [w (atom {:hub (first (hub/step (hub/hub {:mode :service})
                                       {:event :log-changed :roster [{:id "steward" :title "Steward" :labels [] :working? false :conversation nil}]}))
                 :lines [] :effects []})]
    (swap! w assoc :perform
           (fn [f]
             (swap! w update :effects conj f)
             (case (:effect f)
               :write (do (swap! w update :lines conj (parse (:line f))) nil)
               :settings (when env
                           {:event :settings-result :rid (:rid f) :effect (:settings-effect f)
                            :result (run/perform env (:settings-effect f))})
               nil)))
    (feed! w {:event :connection-opened :conn 1 :origin :socket})
    w))

(defn- send! [w conn l]
  (feed! w {:event :connection-line :conn conn :line l})
  (last (:lines @w)))

(defn- with-env [f]
  (let [dir (str (fs/create-temp-dir {:prefix "relay-settings-hub-"}))]
    (try (spit (str dir "/relay.edn") rendered)
         (f dir (run/stand-in-env {:data-dir dir :roles (constantly roles)
                                   :ek (fn [_ argv _] (case (first argv)
                                                        "access" {:calendar "granted" :reminders "granted"}
                                                        "calendars" {:calendars [{:title "Home"}]}
                                                        "lists" {:lists [{:title "Personal"}]}))}))
         (finally (fs/delete-tree dir)))))

(deftest settings-answers-a-screen-and-the-answer-goes-on-to-the-next
  (with-env
    (fn [dir env]
      (let [w (world env)
            a (send! w 1 (req 1 "_relay/settings" {}))]
        (is (= 1 (get a "id")))
        (is (= "list" (get-in a ["result" "step"])))
        (is (= false (get-in a ["result" "done"])))
        (let [b (send! w 1 (req 2 "_relay/settings/answer" {"step" "list" "value" "apple"}))]
          (is (= "apple" (get-in b ["result" "step"]))))
        (let [b (send! w 1 (req 3 "_relay/settings/answer" {"step" "apple" "value" "on"}))
              c (send! w 1 (req 4 "_relay/settings/answer" {"step" "apple-role" "value" "steward"}))]
          (is (= "apple-role" (get-in b ["result" "step"])))
          (is (= "apple-calendars" (get-in c ["result" "step"])))
          (is (= "multi" (get-in c ["result" "ask" "kind"]))))
        (let [d (send! w 1 (req 5 "_relay/settings/answer" {"step" "apple-calendars" "value" ["0"]}))
              e (send! w 1 (req 6 "_relay/settings/answer" {"step" "apple-lists" "value" []}))]
          (is (= "apple-lists" (get-in d ["result" "step"])))
          (is (= "review" (get-in e ["result" "step"]))))
        (is (= rendered (slurp (str dir "/relay.edn"))) "nothing is written until Apply")
        (let [f (send! w 1 (req 7 "_relay/settings/answer" {"step" "review" "value" "apply"}))]
          (is (= "apple-done" (get-in f ["result" "step"])))
          (is (str/includes? (slurp (str dir "/relay.edn")) "mac-calendar")))
        (testing "a late answer is told so, and gets the screen"
          (let [g (send! w 1 (req 8 "_relay/settings/answer" {"step" "review" "value" "apply"}))]
            (is (= "That question is no longer being asked." (get-in g ["result" "problem"])))
            (is (= "apple-done" (get-in g ["result" "step"])))))
        (testing "closing ends it with done"
          (send! w 1 (req 9 "_relay/settings/answer" {"step" "apple-done" "value" "ok"}))
          (let [h (send! w 1 (req 10 "_relay/settings/answer" {"step" "list" "value" "close"}))]
            (is (= true (get-in h ["result" "done"])))
            (is (= "none" (get-in h ["result" "ask" "kind"])))))))))

(deftest settings-refuses-what-it-does-not-take
  (with-env
    (fn [_ env]
      (let [w (world env)]
        (doseq [[params what] [[{"sessionId" "s1"} "a session"] [{"x" 1} "an unknown key"] [[] "a list"] ["x" "a text"]]]
          (let [a (send! w 1 (req 1 "_relay/settings" params))]
            (is (= -32602 (get-in a ["error" "code"])) what)))
        (testing "an answer before the screen"
          (is (= -32000 (get-in (send! w 1 (req 2 "_relay/settings/answer" {"step" "list" "value" "apple"})) ["error" "code"]))))
        (send! w 1 (req 3 "_relay/settings" {}))
        (doseq [[params what] [[{} "nothing"] [{"step" "list"} "no value"] [{"value" "x"} "no step"]
                               [{"step" 1 "value" "x"} "a number step"] [{"step" "list" "value" 1} "a number value"]
                               [{"step" "list" "value" ["a" 1]} "a mixed list"]
                               [{"step" "list" "value" "x" "sessionId" "s"} "an extra key"]]]
          (is (= -32602 (get-in (send! w 1 (req 4 "_relay/settings/answer" params)) ["error" "code"])) what))
        (testing "an answer that is not one of the options is a problem on the screen, not an error"
          (let [a (send! w 1 (req 5 "_relay/settings/answer" {"step" "list" "value" "bogus"}))]
            (is (= "Choose one of the options." (get-in a ["result" "problem"])))))))))

(deftest each-connection-has-its-own-flow-and-it-goes-with-the-connection
  (with-env
    (fn [_ env]
      (let [w (world env)]
        (feed! w {:event :connection-opened :conn 2 :origin :socket})
        (send! w 1 (req 1 "_relay/settings" {}))
        (send! w 1 (req 2 "_relay/settings/answer" {"step" "list" "value" "apple"}))
        (testing "another connection has not opened settings"
          (is (= -32000 (get-in (send! w 2 (req 1 "_relay/settings/answer" {"step" "list" "value" "apple"})) ["error" "code"]))))
        (feed! w {:event :connection-closed :conn 1})
        (is (nil? (get-in (:hub @w) [:conns 1])))
        (testing "a new connection under the same number starts clean"
          (feed! w {:event :connection-opened :conn 1 :origin :socket})
          (is (= -32000 (get-in (send! w 1 (req 1 "_relay/settings/answer" {"step" "apple" "value" "on"})) ["error" "code"]))))))))

(deftest a-second-step-while-one-is-still-running-is-refused
  (let [w (world nil)]
    ;; the :settings effect is never answered, as when macOS is asking
    (send! w 1 (req 1 "_relay/settings" {}))
    (let [a (send! w 1 (req 2 "_relay/settings" {}))]
      (is (= -32000 (get-in a ["error" "code"])))
      (is (= 2 (get a "id"))))
    (testing "the connection going away drops the waiting request, and a late result is ignored"
      (let [n (count (:lines @w))]
        (feed! w {:event :connection-closed :conn 1})
        (feed! w {:event :settings-result :rid 0 :effect {:effect :load} :result {:text "{}" :hash "h" :roles []}})
        (is (= n (count (:lines @w))))))))

;; --- no role reaches it

(deftest nothing-a-role-sends-reaches-settings
  (with-env
    (fn [_ env]
      (let [w (world env)]
        (feed! w {:event :connection-line :conn 1 :line (req 1 "initialize" {:protocolVersion 1})})
        (feed! w {:event :connection-line :conn 1 :line (req 2 "session/new" {:cwd "/w" :mcpServers [] :_meta {"relay/role" "steward"}})})
        (feed! w {:event :conversation-started :role "steward" :wake 7 :labels []})
        (let [before (count (:effects @w))]
          (doseq [m ["_relay/settings" "_relay/settings/answer"]]
            ;; as a request, and as a notification, from the agent
            (feed! w {:event :agent-line :role "steward"
                      :line (req 77 m {"step" "list" "value" "apple"})})
            (feed! w {:event :agent-line :role "steward"
                      :line (line {:jsonrpc "2.0" :method m :params {}})}))
          (is (not-any? #(= :settings (:effect %)) (drop before (:effects @w))))
          (is (nil? (get-in (:hub @w) [:conns 1 :settings]))))))))

(def ^:private allowed
  "The source files that may name relay.settings or its shell: the
  settings code itself, the hub that serves it to a client's connection
  and the service that carries its effects out."
  #{"settings.clj" "settings_edit.clj" "settings_run.clj" "hub.clj" "serve.clj"})

(deftest only-the-hub-and-the-service-name-the-settings-code
  (testing "no tool, card op, page op, surface function or other namespace requires it"
    (doseq [f (fs/glob "src" "**/*.clj")
            :let [name (fs/file-name f)
                  text (slurp (str f))]
            :when (not (allowed name))]
      (is (not (re-find #"relay\.settings(-edit|-run)?\b" text)) (str f " names the settings code"))))
  (testing "the hub names it only for the two client methods"
    (let [text (slurp "src/relay/hub.clj")]
      (is (= #{"\"_relay/settings\"" "\"_relay/settings/answer\""}
             (set (re-seq #"\"_relay/settings[a-z/]*\"" text))))
      (is (= 1 (count (re-seq #"\(settings-request h rid msg\)" text))))))
  (testing "and only a client's line reaches the hub's request dispatch, never an agent's"
    (let [text (slurp "src/relay/hub.clj")]
      (is (= 1 (count (re-seq #"\(dispatch-request " text))))
      (is (re-find #"(?s)\(defn- client-request.*?\(dispatch-request " text)))))

;; --- live reload

(deftest the-live-config-follows-the-file-and-keeps-the-last-good-one
  (let [dir (str (fs/create-temp-dir {:prefix "relay-live-"}))]
    (try
      (spit (str dir "/relay.edn") rendered)
      (let [sys {:data-dir dir :config (relay.config/load-config dir)}
            box (live-config/open sys)
            c0 (live-config/current box dir)]
        (is (nil? (get-in c0 [:ingest "mac-calendar"])))
        (testing "a changed file is read again"
          (spit (str dir "/relay.edn") (relay.settings-edit/edit rendered {:calendar {:to "steward"}}))
          (is (= "steward" (get-in (live-config/current box dir) [:ingest "mac-calendar" :to]))))
        (testing "a broken file keeps the last good config"
          (spit (str dir "/relay.edn") "{:timezone")
          (is (= "steward" (get-in (live-config/current box dir) [:ingest "mac-calendar" :to])))
          (is (:problem (live-config/reload! box dir)))
          (is (= "steward" (get-in (live-config/current box dir) [:ingest "mac-calendar" :to]))))
        (testing "mending it is picked up, and an explicit reload reads at once"
          (spit (str dir "/relay.edn") rendered)
          (is (:ok (live-config/reload! box dir)))
          (is (nil? (get-in (live-config/current box dir) [:ingest "mac-calendar"])))))
      (finally (fs/delete-tree dir)))))
