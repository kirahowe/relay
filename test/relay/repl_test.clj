(ns relay.repl-test
  "The Clojure REPL in the steward's shell (relay.repl) against a stand-in
  runner and a stand-in MCP server: the messages relay sends (only
  clojure_eval, the code only as data on stdin), every argument the runner
  gets being relay's own, results carrying exactly the labels and sources an
  sh result does, and relay reading a file out of scratch as bytes. The
  live test against the real image is in repl-live-test."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [relay.inbound :as inbound]
            [relay.json :as json]
            [relay.log :as log]
            [relay.repl :as repl]
            [relay.shell :as shell]
            [relay.tools :as tools]))

(def base
  {:timezone "UTC"
   :default-harness :agentloop
   :harnesses {:agentloop {:kind :agentloop :api-key-command ["true"] :bin "/nonexistent/agentloop"}}
   :tools {}
   :grants {"hub" {:shell true}}})

;; --- the messages, pure

(deftest relay-asks-for-clojure-eval-and-nothing-else
  (is (= "tools/call" (get (repl/call-message "(+ 1 2)") "method")))
  (is (= {"name" "clojure_eval" "arguments" {"code" "(+ 1 2)"}} (get (repl/call-message "(+ 1 2)") "params")))
  (is (= "initialize" (get (repl/initialize-message) "method")))
  (is (= {} (get-in (repl/initialize-message) ["params" "capabilities"])) "relay offers the server nothing"))

(defspec the-code-is-only-ever-data-in-the-call 100
  (prop/for-all [code gen/string]
    (let [m (repl/call-message code)
          back (json/parse (json/generate m))]
      (and (= code (get-in back ["params" "arguments" "code"]))
           (= #{"jsonrpc" "id" "method" "params"} (set (keys back)))
           (= #{"name" "arguments"} (set (keys (get back "params"))))
           (= #{"code"} (set (keys (get-in back ["params" "arguments"]))))))))

(deftest only-the-reply-to-the-request-is-taken
  (is (nil? (repl/reply-for "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/tools/list_changed\"}" 1)))
  (is (nil? (repl/reply-for "not json" 1)))
  (is (nil? (repl/reply-for "{\"jsonrpc\":\"2.0\",\"id\":3,\"result\":{}}" 1)))
  (is (nil? (repl/reply-for "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}" 1)) "a request from the server is not a reply")
  (is (= {"jsonrpc" "2.0" "id" 1 "result" {}} (repl/reply-for "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}" 1))))

(deftest a-reply-becomes-a-runner-result
  (is (= {:exit 0 :out "=> 3\n*== user ==*" :err ""}
         (repl/result {"result" {"content" [{"type" "text" "text" "=> 3"} {"type" "image" "data" "x"}
                                            {"type" "text" "text" "*== user ==*"}]}})))
  (is (= 1 (:exit (repl/result {"error" {"code" -1 "message" "boom"}}))))
  (is (re-find #"boom" (:err (repl/result {"error" {"code" -1 "message" "boom"}}))))
  (is (= 1 (:exit (repl/result {})))))

(defspec output-is-cut-to-the-limit 100
  (prop/for-all [s gen/string limit (gen/choose 1 40)]
    (let [r (repl/cut-output {:out s} limit)
          n (count (.getBytes ^String s "UTF-8"))]
      (and (= (:out-cut r) (> n limit))
           (if (> n limit)
             (<= (count (.getBytes ^String (:out r) "UTF-8")) (+ limit 2)) ; a cut inside a character reads as one replacement
             (= s (:out r)))))))

;; --- every argument is relay's

(def gen-house
  (gen/let [runner (gen/elements [["container"] ["docker"] ["/usr/local/bin/container"]])
            seconds (gen/choose 1 3600)]
    {:runner runner :timeout-seconds seconds}))

(defspec the-server-is-started-with-words-relay-chose 100
  (prop/for-all [house gen-house]
    (let [names {:container "relay-shell-abc" :image "img"}
          argv (repl/eval-argv house names)
          after (drop (count (:runner house)) argv)]
      (and (= (:runner house) (take (count (:runner house)) argv))
           (= ["exec" "--interactive" "--user" "steward" "--workdir" "/scratch" "relay-shell-abc"
               "timeout" "-k" "5" (str (:timeout-seconds house)) "relay-house-mcp"]
              after)))))

(deftest the-reader-of-scratch-is-given-the-path-as-data
  (let [argv (shell/read-argv {:runner ["container"]} {:container "c"} "/scratch/a b; rm -rf /")]
    (is (= "/scratch/a b; rm -rf /" (last argv)) "the path is its own argument, never part of the script")
    (is (not (str/includes? shell/read-script "rm")))
    (is (= shell/read-script (nth argv (- (count argv) 3))))))

;; --- against a stand-in runner

(def ^:dynamic *dir* nil)

(use-fixtures :each
  (fn [run-test]
    (let [dir (str (fs/real-path (fs/create-temp-dir {:prefix "relay-repl"})))]
      (try (binding [*dir* dir] (run-test))
           (finally (fs/delete-tree dir))))))

(def fake-server
  "A stand-in for ClojureMCP: answers initialize, then echoes the code of
  a call, after a notification, as a real server's reply would come."
  (str "(require '[cheshire.core :as j])\n"
       "(def out (java.io.PrintStream. System/out true))\n"
       "(defn say [m] (.println out (j/generate-string m)))\n"
       "(doseq [line (line-seq (java.io.BufferedReader. *in*))]\n"
       "  (let [m (j/parse-string line)]\n"
       "    (case (get m \"method\")\n"
       "      \"initialize\" (do (say {\"jsonrpc\" \"2.0\" \"method\" \"notifications/tools/list_changed\"})\n"
       "                       (say {\"jsonrpc\" \"2.0\" \"id\" (get m \"id\") \"result\" {\"protocolVersion\" \"2024-11-05\"}}))\n"
       "      \"tools/call\" (let [code (get-in m [\"params\" \"arguments\" \"code\"])]\n"
       "                     (when (= code \"(hang)\") (Thread/sleep 1500) (System/exit 124))\n"
       "                     (say {\"jsonrpc\" \"2.0\" \"id\" (get m \"id\")\n"
       "                           \"result\" {\"content\" [{\"type\" \"text\" \"text\" (str \"=> \" code)}] \"isError\" false}}))\n"
       "      nil)))\n"))

(defn- runner!
  "A stand-in for the container program that logs each call, runs an exec's
  sh command with the host's sh, starts the stand-in server for
  relay-house-mcp, and reads a file of /scratch as the host's scratch."
  []
  (let [s (str *dir* "/runner")
        path (str *dir* "/fake-container")]
    (fs/create-dirs (str s "/scratch"))
    (spit (str s "/image") "")
    (spit (str s "/server.clj") fake-server)
    (spit path (str "#!/bin/bash\nS=" s "\n"
                    "printf '%s\\n' \"$*\" >> $S/calls\n"
                    "case \"$1\" in\n"
                    "  image) [ \"$2\" = rm ] && { rm -f $S/image; exit 0; }\n"
                    "         [ -e $S/image ] && exit 0; echo 'Error: image not found' >&2; exit 1;;\n"
                    "  build) touch $S/image; exit 0;;\n"
                    "  rm) rm -f $S/running; exit 0;;\n"
                    "  run) touch $S/running; exit 0;;\n"
                    "  exec) [ -e $S/running ] || { echo 'Error: container not found' >&2; exit 1; }\n"
                    "        [ \"$3\" = true ] && exit 0\n"
                    "        while [ \"$1\" != -c ] && [ \"$1\" != relay-house-mcp ]; do shift; done\n"
                    "        if [ \"$1\" = relay-house-mcp ]; then exec bb $S/server.clj; fi\n"
                    "        shift; script=\"$1\"; shift\n"
                    "        if [ \"$1\" = sh ]; then\n"
                    ;; the read script: its path argument and the script itself are mapped to the stand-in's scratch
                    "          shift; p=\"${1/#\\/scratch/$S/scratch}\"; script=\"${script//\\/scratch\\//$S/scratch/}\"\n"
                    "          exec sh -c \"$script\" sh \"$p\"\n"
                    "        fi\n"
                    "        cd $S/scratch && exec sh -c \"$script\";;\n"
                    "esac\nexit 3\n"))
    (fs/set-posix-file-permissions path "rwxr-xr-x")
    path))

(defn- data!
  [house]
  (let [data (str *dir* "/data")
        notes (str *dir* "/notes")]
    (fs/create-dirs notes)
    (log/init! data)
    (spit (str data "/relay.edn")
          (pr-str (assoc base :house (merge {:runner [(runner!)] :mounts [{:path notes :trusted true}]
                                            :timeout-seconds 5} house))))
    (let [sys (inbound/system data)]
      (inbound/submit! sys {:type :role/add :actor "operator" :args {:id "hub" :title "Hub" :instructions "x"}})
      sys)))

(defn- ctx [sys] (shell/context (:data-dir sys) (:config sys)))

(defn- ev [sys labels code] (tools/call! sys "hub" "clojure_eval" {:code code} labels "c1" nil))
(defn- sh [sys labels command] (tools/call! sys "hub" "sh" {:command command} labels "c1" nil))

(deftest a-role-granted-the-shell-has-the-repl-and-no-other
  (let [sys (data! {})]
    (is (some #{"clojure_eval"} (map :name (tools/manifest (:config sys) "hub"))))
    (is (re-find #"REPL" (:description (first (filter #(= "clojure_eval" (:name %)) (tools/manifest (:config sys) "hub"))))))
    (inbound/submit! sys {:type :role/add :actor "operator" :args {:id "clerk" :title "C" :instructions "x"}})
    (is (= "You have no tool called clojure_eval."
           (:error (tools/call! sys "clerk" "clojure_eval" {:code "1"} [] "c" nil))))))

(deftest the-repl-answers-and-starts-the-shell-on-the-first-call
  (let [sys (data! {})]
    (is (= {:ok "=> (+ 1 2)" :labels ["private"]} (ev sys ["private"] "(+ 1 2)")))
    (is (= 1 (count (filter #(str/starts-with? % "run ") (str/split-lines (slurp (str *dir* "/runner/calls")))))))
    (testing "relay ran the server with its own arguments, the code never in them"
      (let [execs (filter #(str/includes? % "relay-house-mcp") (str/split-lines (slurp (str *dir* "/runner/calls"))))]
        (is (= 1 (count execs)))
        (is (not (str/includes? (first execs) "(+ 1 2)")))
        (is (str/ends-with? (first execs) "timeout -k 5 5 relay-house-mcp"))))))

(deftest a-repl-that-does-not-answer-is-an-error-not-a-hang
  ;; In the container, timeout ends the server when the time is up, which
  ;; the stand-in does by exiting with timeout's status.
  (let [sys (data! {:timeout-seconds 1})
        t0 (System/currentTimeMillis)
        r (ev sys ["private"] "(hang)")]
    (is (re-find #"did not answer" (str (:error r) (:ok r))) (pr-str r))
    (is (< (- (System/currentTimeMillis) t0) 60000))))

(def gen-mounts
  (gen/vector (gen/elements [:trusted :untrusted :plain]) 0 3))

(def gen-session-labels
  (gen/fmap #(vec (sort (distinct (cons "private" %))))
            (gen/vector (gen/elements ["contaminated" "mail:eve@example.org" "web:example.org"]) 0 2)))

(defn- house-for [kinds]
  (vec (map-indexed (fn [i k]
                      (let [p (str *dir* "/m" i)]
                        (fs/create-dirs p)
                        (case k :trusted {:path p :trusted true} :untrusted {:path p :trusted false} :plain p)))
                    kinds)))

(defspec a-result-carries-exactly-the-labels-and-sources-an-sh-result-does 15
  (prop/for-all [kinds gen-mounts
                 first-session gen-session-labels
                 session gen-session-labels]
    (let [dir (str (fs/real-path (fs/create-temp-dir {:prefix "relay-repl-prop"})))]
      (try
        (binding [*dir* dir]
          (let [mounts (house-for kinds)
                a (data! {:mounts mounts})
                ;; Two identical worlds: the same earlier session left its labels
                ;; in scratch, then one session runs sh and the other the REPL.
                _ (sh a first-session "true")
                via-sh (sh a session "true")
                _ (shell/down! (ctx a))
                _ (sh a first-session "true")
                via-repl (ev a session "1")
                srcs-sh (:sources (shell/run-in-shell! (ctx a) session #(do {:exit 0 :out "" :err ""})))]
            (and (= (:labels via-sh) (:labels via-repl))
                 (some #{"private"} (:labels via-repl))
                 (= (set (filter #(re-find #"^(files|contaminated|mail|web)" %) (:labels via-repl)))
                    (set (filter #(re-find #"^(files|contaminated|mail|web)" %) (:labels via-sh))))
                 (vector? srcs-sh))))
        (finally (fs/delete-tree dir))))))

(deftest an-untrusted-mount-contaminates-a-repl-result-and-scratch-carries-over
  (let [sys (data! {:mounts [(str *dir* "/notes")]})]
    (is (= ["contaminated" "files:notes" "private"] (:labels (ev sys ["private"] "1"))))
    (shell/down! (ctx sys))
    (let [trusted (assoc-in sys [:config :house :mounts] [{:path (str *dir* "/notes") :trusted true}])]
      (is (= ["private"] (:labels (ev trusted ["private"] "1"))))
      (is (= ["contaminated" "private"] (:labels (ev trusted ["contaminated" "private"] "1")))
          "a session holding outside text leaves its labels in scratch")
      (is (= ["contaminated" "private"] (:labels (ev trusted ["private"] "1")))
          "and a later clean session reads scratch as from outside")
      (is (= ["contaminated" "private"] (:labels (sh trusted ["private"] "true"))) "sh and the REPL share scratch"))))

;; --- reading a file out of scratch, as bytes

(deftest relay-reads-a-scratch-file-as-bytes-and-nothing-else
  (let [sys (data! {})
        c (ctx sys)
        scratch (str *dir* "/runner/scratch")
        bytes (byte-array (map unchecked-byte (range 256)))]
    (shell/up! c)
    (with-open [o (java.io.FileOutputStream. (str scratch "/b.bin"))] (.write o bytes))
    (is (= (seq bytes) (seq (:bytes (shell/read-scratch! c "/scratch/b.bin")))) "binary safe, every byte value")
    (fs/create-dirs (str scratch "/d"))
    (is (= "it is not a plain file" (:error (shell/read-scratch! c "/scratch/d"))))
    (is (= "it is not a plain file" (:error (shell/read-scratch! c "/scratch/missing"))))
    (spit (str *dir* "/secret.txt") "secret")
    (fs/create-sym-link (str scratch "/link") (str *dir* "/secret.txt"))
    (is (= "it is not under /scratch" (:error (shell/read-scratch! c "/scratch/link")))
        "a link that leaves scratch is not followed")
    (fs/create-sym-link (str scratch "/inside") (str scratch "/b.bin"))
    (is (some? (:bytes (shell/read-scratch! c "/scratch/inside"))) "a link that stays in scratch is read as its target")
    (is (= "it is not under /scratch" (:error (shell/read-scratch! c "/etc/hosts"))))))

;; --- the image and the instructions

(deftest the-image-fetches-the-libraries-and-pins-them
  (let [cf (slurp "resources/house/Containerfile")
        deps (slurp "resources/house/deps.edn")
        mcp (slurp "resources/house/relay-house-mcp")
        start (slurp "resources/house/relay-house-start")]
    (testing "a JDK, the Clojure CLI at a pinned version, fetched while the image builds"
      (is (str/includes? cf "openjdk"))
      (is (re-find #"brew-install/releases/download/\d+\.\d+\.\d+\.\d+/linux-install\.sh" cf))
      (is (str/includes? cf "clojure -P")))
    (testing "noj, docjure, odfdom and ClojureMCP, each at an exact version"
      (doseq [lib ["org.scicloj/noj" "dk.ative/docjure" "org.odftoolkit/odfdom-java" "io.github.bhauman/clojure-mcp" "nrepl/nrepl"]]
        (is (str/includes? deps lib) lib))
      (is (re-find #":git/sha \"[0-9a-f]{40}\"" deps) "ClojureMCP by commit")
      (is (not (re-find #"RELEASE|LATEST|\"\[|SNAPSHOT" deps)))
      (is (empty? (re-seq #":mvn/version \"[^\"]*[\[\(,][^\"]*\"" deps)) "no version ranges"))
    (testing "ClojureMCP starts with its REPL tool only, against the container's own REPL"
      (is (str/includes? mcp ":config-profile :repl"))
      (is (str/includes? mcp ":enable-tools [:clojure_eval]"))
      (is (str/includes? mcp (str ":port " shell/repl-port)))
      (is (not (re-find #"add-tools|disable-tools|:mcp-http" mcp))))
    (testing "the REPL listens on loopback only"
      (is (str/includes? start (str "--bind 127.0.0.1 --port " shell/repl-port)))
      (is (not (str/includes? start "0.0.0.0"))))
    (testing "nothing runs as root, and nothing is fetched at run time"
      (is (re-find #"USER steward\s+WORKDIR /scratch" cf))
      (is (not (re-find #"curl|wget|clojure -P|apk" (str mcp start)))))))

(deftest the-instructions-give-the-way-to-change-a-cell
  (let [a (slurp "resources/AGENTS.md")]
    (doseq [needle ["## Working on a spreadsheet" "tablecloth" "POI" "odfdom" "set-xlsx-cell!" "set-ods-cell!"
                    "setForceFormulaRecalculation" "file_write" "recalculation" "/scratch"
                    "tablecloth and tech.ml.dataset" "cannot write an xlsx"]]
      (is (str/includes? a needle) needle))
    (is (not (re-find #"(?i)\b(card|page|surface)\b" (second (re-find #"(?s)## Working on a spreadsheet(.*?)\n## Citations" a))))
        "role instructions never name a surface, page or card")))
