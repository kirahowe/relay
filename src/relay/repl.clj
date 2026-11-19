(ns relay.repl
  "The Clojure REPL in the steward's shell, and clojure_eval, the tool a
  role works in it with.

  A REPL keeps running inside the container (relay-house-start, nREPL on
  the container's loopback, so what a role defines stays defined between
  calls). relay reaches it the way the open standard says: ClojureMCP,
  inside the container, serves its REPL tool over stdio, and relay is the
  MCP client. relay starts the server with the runner's exec for each call
  (shell/mcp-argv), asks for clojure_eval and nothing else, and closes it.
  The server is started with only that tool enabled, and relay never
  names another, so ClojureMCP's file and shell tools are out of reach.

  The walls are the shell's. The container has no network and a read-only
  root, so the REPL has no way out and no way to write anything but
  scratch; relay composes every argument the runner gets, and the model's
  code is only ever the `code` string inside a JSON-RPC message on stdin.
  What a result shows carries the labels and sources an sh result does,
  because both run through shell/run-in-shell!: the operator's files are
  private, untrusted mounts contaminate, and what any session could have
  left in scratch carries over.

  Pure: the messages relay sends and what it makes of the replies. The
  edge, eval!, runs the server."
  (:require [babashka.process :as p]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [relay.json :as json]
            [relay.shell :as shell])
  (:import (java.io BufferedReader InputStreamReader)
           (java.nio.charset StandardCharsets)))

(def tool-name "clojure_eval")

(def protocol-version "2025-03-26")

(defn initialize-message []
  {"jsonrpc" "2.0" "id" 1 "method" "initialize"
   "params" {"protocolVersion" protocol-version
             "capabilities" {}
             "clientInfo" {"name" "relay" "version" "1"}}})

(def initialized-message {"jsonrpc" "2.0" "method" "notifications/initialized"})

(defn call-message
  "The request that runs `code` with the REPL tool. Nothing else is ever
  asked of the server."
  [code]
  {"jsonrpc" "2.0" "id" 2 "method" "tools/call"
   "params" {"name" tool-name "arguments" {"code" code}}})

(defn reply-for
  "The decoded message in `line` if it is the reply to request `id`, else nil."
  [line id]
  (let [m (json/object line)]
    (when (and (map? m) (= id (get m "id")) (not (contains? m "method")))
      m)))

(defn result
  "What a tools/call reply says, in the shape run-runner! returns: the
  text blocks joined as :out, and :exit 0, or 1 with the text as :err
  when the server reports an error of its own (as a result, not as the
  evaluation's own error, which is part of the text)."
  [reply]
  (let [err (get reply "error")
        r (get reply "result")
        text (str/join "\n" (for [c (get r "content") :when (= "text" (get c "type"))] (str (get c "text"))))]
    (cond
      err {:exit 1 :out "" :err (str "The REPL said: " (or (get err "message") (pr-str err)))}
      (not (map? r)) {:exit 1 :out "" :err "The REPL gave no result."}
      :else {:exit 0 :out text :err ""})))

(defn cut-output
  "`r`'s :out cut to `limit` bytes, with :out-cut set when it was cut."
  [r limit]
  (let [b (.getBytes ^String (:out r) StandardCharsets/UTF_8)]
    (if (> (count b) limit)
      (assoc r :out (String. b 0 (int limit) StandardCharsets/UTF_8) :out-cut true)
      (assoc r :out-cut false))))

;; --- the edge

(defn- write-line! [out m]
  (.write ^java.io.Writer out (str (json/generate m) "\n"))
  (.flush ^java.io.Writer out))

(defn- read-reply
  "Reads lines from `rdr` until the reply to `id`, or the end of the
  stream: the server may print other lines, which are ignored."
  [^BufferedReader rdr id]
  (loop []
    (when-let [line (.readLine rdr)]
      (or (reply-for line id) (recur)))))

(defn eval-argv
  "The command run for one clojure_eval, for tests to see."
  [house names]
  (shell/mcp-argv house names (:timeout-seconds (merge shell/defaults house))))

(defn run-eval!
  "Starts the REPL's MCP server with `argv`, evaluates `code`, and ends the
  server. Returns what run-runner! does ({:exit :out :err :out-cut
  :err-cut :timed-out :ms}). The server is killed when the call ends, and
  by timeout inside the VM when it hangs."
  [argv code {:keys [ms limit]}]
  (let [t0 (System/currentTimeMillis)
        prog (#'shell/program argv)
        proc (p/process (into [prog] (rest argv))
                        {:in :stream :out :stream :err :stream
                         :env {"PATH" "/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin"
                               "HOME" (System/getProperty "user.home")}})
        out (io/writer (:in proc))
        rdr (BufferedReader. (InputStreamReader. ^java.io.InputStream (:out proc) StandardCharsets/UTF_8))
        err (future (#'shell/read-bounded (:err proc) 4096))
        done (future
               (try
                 (write-line! out (initialize-message))
                 (if-not (read-reply rdr 1)
                   ::no-reply
                   (do (write-line! out initialized-message)
                       (write-line! out (call-message code))
                       (or (read-reply rdr 2) ::no-reply)))
                 (catch java.io.IOException _ ::no-reply)))
        reply (deref done ms ::timeout)
        ended (- (System/currentTimeMillis) t0)]
    (p/destroy-tree proc)
    (cond
      (= ::timeout reply)
      (do (future-cancel done)
          {:exit -1 :out "" :err "" :timed-out true :ms ended})
      (= ::no-reply reply)
      (let [[e _] (deref err 2000 ["" false])
            e (str/trim e)]
        {:exit 1 :out "" :err (if (str/blank? e) "The REPL did not answer." e) :out-cut false :err-cut false
         :timed-out false :ms ended})
      :else
      (-> (result reply)
          (cut-output limit)
          (assoc :err-cut false :timed-out false :ms ended)))))

(defn eval!
  "Evaluates `code` in the REPL for a session holding `session-labels`.
  Returns {:content :labels :sources} as shell/sh! does."
  [{:keys [house names] :as ctx} session-labels code]
  (let [{:keys [timeout-seconds output-limit]} (merge shell/defaults house)]
    (shell/run-in-shell! ctx session-labels
                         #(run-eval! (eval-argv house names) code
                                     {:ms (* 1000 (+ timeout-seconds 30)) :limit output-limit}))))

(defn tool-description [house]
  (let [{:keys [timeout-seconds]} (merge shell/defaults house)]
    (str "Evaluate Clojure in a REPL that keeps running in your Linux machine, with no network. What you"
         " define stays defined until the machine restarts. It has tablecloth and tech.ml.dataset"
         " (require them from scicloj noj) to read and compute on a sheet, docjure and Apache POI to"
         " change cells of an xlsx, and odfdom for an ODS. Write files only under " shell/scratch ". An"
         " evaluation may run " timeout-seconds " seconds. The operator's files are read-only there; to"
         " change one, save the result in " shell/scratch " and give it to the file-writing tool.")))
