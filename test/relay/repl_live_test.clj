(ns relay.repl-live-test
  "The REPL and the file-writing tool against the real runner, Apple
  container: the image builds with the REPL's libraries fetched into it,
  clojure_eval answers through ClojureMCP inside the container and keeps
  state between calls, the REPL has no way out, and the way
  resources/AGENTS.md tells a role to change a cell keeps every other cell,
  formula and style of an artificial xlsx and an artificial ODS, with a
  formula recalculated. Then a write through file_write puts such a file
  in a folder, and undo restores the original byte for byte.

  Follows shell-live-test: a fresh data directory for each run, container
  and image removed by name at the end, skipped when `container` is not
  installed, and one clear failure when Apple's container service is
  stopped."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest do-report is testing]]
            [relay.container-service :as service]
            [relay.core :as core]
            [relay.edits :as edits]
            [relay.inbound :as inbound]
            [relay.log :as log]
            [relay.shell :as shell]
            [relay.tools :as tools]))

(def container-bin
  (some-> (fs/which "container" {:paths ["/opt/homebrew/bin" "/usr/local/bin" "/usr/bin"]}) str))

(def ^:private stopped (delay (some-> container-bin service/stopped)))

(defn- settings
  "Books edits `folder`, a trusted :house mount, and works in a shell of
  its own; the steward shares the house's untrusted `downloads` mount
  (relay#385)."
  [folder downloads]
  {:timezone "UTC"
   :default-harness :agentloop
   :harnesses {:agentloop {:kind :agentloop :api-key-command ["true"] :bin "/nonexistent/agentloop"}}
   :house {:runner [container-bin] :mounts [downloads {:path folder :trusted true}]
           :timeout-seconds 170 :cpus 2 :memory "2G"}
   :grants {"books" {:shell true :edit [folder]}
            "steward" {:shell true}}})

(defn- fixture [n] (slurp (str "test/fixtures/sheets/" n ".txt")))

(defn documented-code
  "The functions resources/AGENTS.md tells a role to change a cell with,
  as the text a role would evaluate: every code block of its spreadsheet
  section that starts at a ;; set-xlsx-cell or ;; set-ods-cell marker."
  []
  (let [lines (str/split-lines (slurp "resources/AGENTS.md"))
        section (->> lines (drop-while #(not= "## Working on a spreadsheet" %)) rest (take-while #(not (str/starts-with? % "## "))))
        start (first (keep-indexed (fn [i l] (when (str/starts-with? (str/triml l) ";; set-xlsx-cell") i)) section))
        block (take-while #(or (str/blank? %) (str/starts-with? % "       ")) (drop start section))]
    (str/join "\n" (map #(if (str/blank? %) "" (subs % 7)) block))))

(deftest ^:volley/serial the-documented-way-to-change-a-cell-keeps-everything-else
  (cond
    (not container-bin)
    (println "SKIPPED: Apple container is not installed, so the REPL's live test cannot run")

    @stopped
    (do-report {:type :fail :message @stopped
                :expected "Apple's container service to be running" :actual "it is stopped"})

    :else
    (let [dir (str (fs/real-path (fs/create-temp-dir {:prefix "relay-repl-live"})))
          data (str dir "/data")
          folder (str dir "/finance")
          downloads (str dir "/downloads")
          _ (do (fs/create-dirs folder) (fs/create-dirs downloads) (log/init! data)
                (spit (str data "/relay.edn") (pr-str (settings folder downloads))))
          sys (inbound/system data)
          ctx (shell/context data (:config sys) (shell/house-of (:config sys) "books"))
          steward-ctx (shell/context data (:config sys) (shell/house-of (:config sys) "steward"))
          ev (fn [code] (tools/call! sys "books" "clojure_eval" {:code code} ["private"] "c" nil))
          sh (fn [command] (tools/call! sys "books" "sh" {:command command} ["private"] "c" nil))]
      (inbound/submit! sys {:type :role/add :actor "operator" :args {:id "books" :title "Books" :instructions "x"}})
      (inbound/submit! sys {:type :role/add :actor "operator" :args {:id "steward" :title "Steward" :instructions "x"}})
      (try
        (is (= {:restarted false} (shell/build! ctx)) "the image builds, fetching the REPL's libraries")
        (is (= :started (shell/up! ctx)))
        (testing "clojure_eval answers, and what it defines stays defined"
          (let [r (ev "(+ 1 2)")]
            (is (str/starts-with? (:ok r) "=> 3") (pr-str r))
            (is (= ["private"] (:labels r))))
          (ev "(def kept 41)")
          (is (str/includes? (:ok (ev "(inc kept)")) "=> 42")))
        (testing "the REPL has no way out, and its root is read-only"
          (is (re-find #"(?i)exception|error|unknown|refused|unreachable"
                       (:ok (ev "(slurp \"http://1.1.1.1/\")"))))
          (is (re-find #"(?i)read-only|denied|exception" (:ok (ev "(spit \"/etc/x\" \"x\")")))))
        (testing "the libraries are in the image: no fetching when it runs"
          (is (str/includes? (:ok (ev "(require '[tablecloth.api :as tc] '[tech.v3.libs.poi :as poi] '[dk.ative.docjure.spreadsheet :as x]) (class (tc/dataset {:a [1]}))"))
                             "tech.v3.dataset.impl.dataset.Dataset")))
        (testing "xlsx: one cell changes, every other cell, formula and style stays; the formulas recalculate"
          (ev (str (documented-code) "\n" (fixture "make_xlsx")))
          (ev "(set-xlsx-cell! \"/scratch/a.xlsx\" \"/scratch/b.xlsx\" \"Budget\" 1 1 1300)")
          (let [out (:ok (ev (fixture "compare_xlsx")))]
            (is (str/includes? out ":sheets true") out)
            (is (str/includes? out "[[\"Budget\" [1 1] 1200.0 1300.0 true]]") out)
            (is (str/includes? out ":other true") out)
            (is (str/includes? out ":ncells true") out)
            (is (str/includes? out ":recalculated 1750.5") out)
            (is (str/includes? out ":notes 3501.0") "a formula on another sheet recalculated too")))
        (testing "xlsx: a formula POI cannot calculate is reported, and the ones after it still recalculate"
          (ev (str "(import '(org.apache.poi.xssf.usermodel XSSFWorkbook) '(java.io FileOutputStream))"
                   "(let [wb (XSSFWorkbook.) b (.createSheet wb \"Budget\") s (.createSheet wb \"Summary\")"
                   "      r0 (.createRow b 0) r1 (.createRow b 1)]"
                   "  (.setCellValue (.createCell r0 0) 100.0)"
                   "  (.setCellFormula (.createCell r0 1) \"A1*2\")"
                   "  (.setCellFormula (.createCell r1 0) \"_xlfn.FORECAST.ETS(1,A1:A1,A1:A1)\")"
                   "  (.setCellFormula (.createCell r1 1) \"A1+B1\")"
                   "  (.setCellFormula (.createCell (.createRow s 0) 0) \"Budget!B1+1\")"
                   "  (with-open [o (FileOutputStream. \"/scratch/u.xlsx\")] (.write wb o)))"))
          (let [out (:ok (ev "(pr-str (set-xlsx-cell! \"/scratch/u.xlsx\" \"/scratch/u2.xlsx\" \"Budget\" 0 0 500))"))]
            (is (str/includes? out "Budget!A2") "the formula that could not be calculated is named")
            (is (not (str/includes? out "Budget!B2"))))
          (let [out (:ok (ev (str "(with-open [in (java.io.FileInputStream. \"/scratch/u2.xlsx\") wb (org.apache.poi.ss.usermodel.WorkbookFactory/create in)]"
                                  "(pr-str [(.getNumericCellValue (.getCell (.getRow (.getSheet wb \"Budget\") 1) 1))"
                                  "         (.getNumericCellValue (.getCell (.getRow (.getSheet wb \"Summary\") 0) 0))]))")))]
            (is (str/includes? out "[1500.0 1001.0]") out))
          (testing "a cell that holds a formula is refused, not silently left"
            (is (re-find #"Budget!\$?B\$?1 holds a formula"
                         (:ok (ev "(try (set-xlsx-cell! \"/scratch/u.xlsx\" \"/scratch/u3.xlsx\" \"Budget\" 0 1 999) (catch Exception e (ex-message e)))"))))))
        (testing "tablecloth reads the sheet as values"
          (let [out (:ok (ev (str "(require '[tablecloth.api :as tc] '[tech.v3.libs.poi :as poi])"
                                  "(def sheets (into {} (map (juxt tc/dataset-name identity)) (poi/workbook->datasets \"/scratch/b.xlsx\")))"
                                  "(pr-str (vec ((sheets \"Budget\") \"Amount\")))")))]
            (is (str/includes? out "[1300.0 450.5 1750.5]") out)))
        (testing "ODS: the same"
          (ev (fixture "make_ods"))
          (ev "(set-ods-cell! \"/scratch/a.ods\" \"/scratch/b.ods\" \"Budget\" 1 1 1300)")
          (let [out (:ok (ev (fixture "compare_ods")))]
            (is (str/includes? out ":sheets true") out)
            (is (str/includes? out ":diffs []") out)
            (is (str/includes? out ":ncells true") out)
            (is (str/includes? out "[[\"Budget\" [1 1] \"1,200.00\" \"1300.0\"]]") "only the edited cell's text changed")
            (is (str/includes? out ":formula-results-dropped \"\"") "formula results are cleared so they are calculated on opening")))
        (testing "file_write: the file reaches the folder as the same bytes, and undo restores the original exactly"
          (let [to (str folder "/Budget.xlsx")
                original (.getBytes "PK\u0003\u0004 an artificial earlier workbook" "UTF-8")]
            (java.nio.file.Files/write (fs/path to) ^bytes original (make-array java.nio.file.OpenOption 0))
            (let [r (tools/call! sys "books" "file_write" {:from "/scratch/b.xlsx" :to to} ["private"] "c" nil)
                  in-container (str/trim (:ok (sh "sha256sum < /scratch/b.xlsx | cut -d' ' -f1")))
                  on-host (apply str (map #(format "%02x" (bit-and % 0xff))
                                          (.digest (java.security.MessageDigest/getInstance "SHA-256")
                                                   (java.nio.file.Files/readAllBytes (fs/path to)))))]
              (is (:ok r) (pr-str r))
              (is (= in-container on-host) "relay wrote the bytes the role made")
              (let [id (:id (first (core/edit-calls (inbound/current-state sys))))]
                (is (:ok (edits/undo! sys id)))
                (is (= (seq original) (seq (java.nio.file.Files/readAllBytes (fs/path to)))) "the original, exactly")))))
        (testing "the write tool cannot be pointed at what is not scratch"
          (let [r (tools/call! sys "books" "file_write" {:from "/etc/passwd" :to (str folder "/x.csv")} ["private"] "c" nil)]
            (is (re-find #"not under /scratch" (str (:error r))) (pr-str r))))
        (testing "Books' shell sees only the trusted folder; the steward's sees both"
          (is (= :started (shell/up! steward-ctx)))
          (is (not (str/includes? (:ok (sh (str "ls " folder))) "No such file")) "Books sees its folder")
          (is (str/includes? (:ok (sh (str "ls " downloads))) "No such file") "and not the steward's untrusted mount")
          (let [r (tools/call! sys "steward" "sh" {:command (str "ls " folder)} ["private"] "c" nil)]
            (is (not (str/includes? (:ok r) "No such file")) "the steward sees Finance, a trusted mount, read only"))
          (let [r (tools/call! sys "steward" "sh" {:command (str "ls " downloads)} ["private"] "c" nil)]
            (is (= ["contaminated" "files:downloads" "private"] (:labels r)) "its own results are outside text")))
        (testing "a steward that ran a command in its shell does not stop Books writing"
          (tools/call! sys "steward" "sh" {:command "echo x > /scratch/leak.csv"} ["private" "contaminated" "mail:eve@example.org"] "c" nil)
          (sh "echo a,b > /scratch/m.csv")
          (is (:ok (tools/call! sys "books" "file_write" {:from "/scratch/m.csv" :to (str folder "/m.csv")} ["private"] "c" nil)))
          (let [r (tools/call! sys "books" "file_write" {:from "/scratch/leak.csv" :to (str folder "/leak.csv")} ["private"] "c" nil)]
            (is (:error r) "the steward's file is not in Books' scratch")
            (is (not (fs/exists? (str folder "/leak.csv"))))))
        (testing "scratch of Books' own that has held outside text stops the writes"
          (sh "echo a,b > /scratch/n.csv")
          (is (:ok (tools/call! sys "books" "file_write" {:from "/scratch/n.csv" :to (str folder "/n.csv")} ["private"] "c" nil)))
          (let [dirty (tools/call! sys "books" "sh" {:command "echo x > /scratch/y.csv"} ["private" "contaminated"] "c" nil)]
            (is (:ok dirty))
            (let [r (tools/call! sys "books" "file_write" {:from "/scratch/y.csv" :to (str folder "/y.csv")} ["private"] "c" nil)]
              (is (re-find #"held text from outside" (str (:error r))) (pr-str r)))))
        (finally
          (shell/run-runner! (shell/remove-argv (:house ctx) (:names ctx)) {:ms 60000})
          (shell/run-runner! (shell/remove-argv (:house steward-ctx) (:names steward-ctx)) {:ms 60000})
          (shell/run-runner! [container-bin "image" "rm" (:image (:names ctx))] {:ms 60000})
          (fs/delete-tree dir))))))
