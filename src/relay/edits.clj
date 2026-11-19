(ns relay.edits
  "Carrying out a file-writing call and undoing one: relay.edit decides,
  this does it, under the data directory's files lock (the one relay.moves
  takes, so a move and a write never run at once), and records each step
  in the log through relay.inbound. The old bytes are kept in the data
  directory, under edits/<number>/, with the bytes written."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [relay.config :as config]
            [relay.core :as core]
            [relay.edit :as edit]
            [relay.files :as files]
            [relay.inbound :as inbound]
            [relay.moves :as moves]
            [relay.provenance :as provenance]
            [relay.shell :as shell]))

(defn- refuse! [msg]
  (throw (ex-info msg {:relay/rejected :invalid :relay/labels [core/private-label]})))

(defn- dir-for [data-dir id] (str (fs/path data-dir "edits" (str id))))
(defn- original-file [data-dir id] (str (dir-for data-dir id) "/original"))
(defn- written-file [data-dir id] (str (dir-for data-dir id) "/written"))
(defn- notes-file [data-dir id] (str (dir-for data-dir id) "/notes"))

(defn read-notes
  "What write `id` could not keep (extended attributes, an ACL), as lines
  for the operator, [] when it kept everything."
  [data-dir id]
  (let [f (notes-file data-dir id)]
    (if (fs/exists? f) (vec (remove str/blank? (str/split-lines (slurp f)))) [])))

(defn write-file!
  "Carries out a write for `actor`, a session holding `labels`: the file
  at `from` in the shell's scratch directory becomes the file at `to`.
  Returns {:content :labels}. Refuses, writing nothing, when any check
  fails; the refusal says why. The write is recorded before anything
  changes (edit/writing, with the fingerprints) and what happened after
  (edit/written or edit/failed), so a relay stopped between the two leaves
  a call that says to check by hand."
  [sys actor labels from to & [{:keys [session-wake sources]}]]
  (moves/lock! (:data-dir sys)
    (fn []
      (let [config (:config sys)
            data-dir (:data-dir sys)
            granted (edit/folders config actor)
            _ (when (empty? granted) (core/reject! :forbidden "You have no folders to edit." [core/private-label]))
            ;; The backstop of the split by task, said plainly here and
            ;; enforced again by the log's rules (core :edit/start). The
            ;; scratch directory read below is the actor's own house's:
            ;; no other role's shell can have written to it.
            _ (when (provenance/outside? labels)
                (refuse! "This session holds text from outside, so relay will not write your files. Ask the operator."))
            _ (when-let [why (edit/scratch-path-problem from)] (refuse! (str "from: " why ".")))
            ctx (shell/context data-dir config (shell/house-of config actor))
            _ (when-let [held (seq (provenance/sources (shell/scratch-labels-now ctx)))]
                (refuse! (str "Your shell's scratch directory has held text from outside (" (str/join ", " held)
                              "), which the file could contain, so relay will not write it. The operator can"
                              " restart your shell (relay house down " actor ") and you start the file again.")))
            roots (files/real-roots granted data-dir)
            {:keys [bytes error]} (shell/read-scratch! ctx from)
            _ (when error (refuse! (str "from: relay could not take " from ": " error ".")))
            t (edit/probe-target to)
            _ (when-let [why (edit/write-problem to bytes t roots)] (refuse! (str "Nothing was written. " why ".")))
            real (:real t)
            root (first (filter #(files/under? real %) roots))
            existed (= "file" (:kind t))
            old (when existed (edit/read-file-bytes real))
            _ (when (and existed (nil? old)) (refuse! (str "Nothing was written. relay cannot read " to ".")))
            before (when existed (edit/fingerprint-bytes old))
            after (edit/fingerprint-bytes bytes)
            submit (fn [type args]
                     (inbound/submit! sys (cond-> {:type type :actor actor :args args :labels labels}
                                            session-wake (assoc :session-wake session-wake)
                                            sources (assoc :sources sources))))
            id (:seq (first (submit :edit/start (cond-> {:target real :root root :existed existed
                                                         :after after :from from}
                                                  existed (assoc :before before)))))
            kept (volatile! nil)
            fail! (fn [why]
                    (submit :edit/finish {:call id :ok false :why why})
                    (refuse! (str "Nothing was written: " why ".")))]
        (try
          (edit/keep-backup! (original-file data-dir id) old (written-file data-dir id) bytes
                             (when existed (edit/read-xattrs real)) (when existed (edit/read-acl real)))
          ;; The file must still be the one the kept copy is of.
          (when (and existed (not= before (some-> (edit/read-file-bytes real) edit/fingerprint-bytes)))
            (throw (ex-info "the file changed while relay was making ready to write it" {})))
          (when existed
            (vreset! kept (edit/replace-file! real bytes id)))
          (when-not existed
            (edit/create-file! real bytes id))
          (catch clojure.lang.ExceptionInfo e
            (if (:relay/rejected (ex-data e)) (throw e) (fail! (edit/why-failed e))))
          (catch Exception e (fail! (edit/why-failed e))))
        (let [now (some-> (edit/read-file-bytes real) edit/fingerprint-bytes)]
          (if (= after now)
            (let [notes (edit/loss-notes @kept)]
              (submit :edit/finish {:call id :ok true})
              ;; What the new file could not keep is kept for relay edits.
              (when (seq notes) (spit (notes-file data-dir id) (str (str/join "\n" notes) "\n")))
              {:content (edit/written-text id real existed after notes)
                 :labels (core/union labels [core/private-label])})
            (fail! "the file on the disk is not what relay wrote")))))))

(defn undo!
  "Puts back what write `id` changed, for the operator: the kept original
  of a file it replaced, or no file for one it made. Refuses, touching
  nothing, when the file is not exactly what the write left (it changed
  since, moved or is gone). Returns {:ok lines} or {:refused lines}."
  [sys id]
  (moves/lock! (:data-dir sys)
    (fn []
      (let [data-dir (:data-dir sys)
            state (inbound/current-state sys)
            c (core/edit-call state id)
            again (str "relay undo " id)
            backup (original-file data-dir id)]
        (if-not c
          {:refused [(str "There is no write " id ". relay edits lists them.")]}
          (let [w (edit/world-now c backup)
                why (edit/undo-problem c w again)]
            (if why
              {:refused [why]}
              (let [lost (volatile! nil)
                    done (try (case (edit/undo-action c)
                                :restore (vreset! lost (edit/replace-file! (:target c) (java.nio.file.Files/readAllBytes (fs/path backup)) (str id "u")
                                                                           (edit/read-kept-xattrs backup)))
                                :remove (edit/remove-file! (:target c)))
                              nil
                              (catch Exception e (edit/why-failed e)))]
                (if done
                  {:refused [(str "write " id " could not be undone: " done ". Nothing else changed.")]}
                  (do (inbound/submit! sys {:type :edit/undo :actor core/operator :args {:call id} :labels []})
                      ;; The undo puts back bytes, permissions and extended
                      ;; attributes. It says what it could not: an attribute
                      ;; the disk refused, and an ACL, which relay does not
                      ;; restore (the original's, and any the file has now).
                      (let [notes (edit/loss-notes {:lost-xattrs (:lost-xattrs @lost)
                                                    :acl (vec (distinct (concat (edit/read-kept-acl backup) (:acl @lost))))})]
                        {:ok (into [(if (:existed c)
                                      (str "Undid write " id ": " (:target c) " is the version from before it"
                                           (when (seq notes) ", except for what follows") ".")
                                      (str "Undid write " id ": " (:target c) " is gone, since the write made it. The"
                                           " written file is kept in " (dir-for data-dir id) "."))]
                                   notes)})))))))))))

(defn undo-outcome
  "Undo for a client (_relay/undo) and for relay undo: the number names a
  file write or a file move, which share the log's numbers. {:ok lines}
  or {:refused lines}, as moves/undo-outcome gives."
  [sys id]
  (if (core/edit-call (inbound/current-state sys) id)
    (undo! sys id)
    (moves/undo-outcome sys id)))
