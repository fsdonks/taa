;;scripts to help us automate will's release process.
(ns taa.pipeline.release
  (:require [taa  [util :as taa-util]]
            [taapost [shave :as shave]
             [bcd :as bcd]
             [nlist :as nlist]
             [util :as u]]
            [spork.util [io :as io] [table :as tbl]]
            [tablecloth.api :as tc]
            [spork.util.excel.core :as xl]
            [clj-time [core :as time] [local :as loc]]
            [clojure.spec.alpha :as s]))

;;TODO: Slightly hacky, but internal library detail, meh.
;;variable.
;;unit-detail dynvar, used for computing cleanup ops and expansions.
(def ^:dynamic *ud*)
(def ^:dynamic *verify* :fail)

(defn today []
  (->> (java.util.Date.)
       (.format (new java.text.SimpleDateFormat "ddMMMyy"))
       (clojure.string/upper-case)))

(defn chart-label [scenario]
  (str "TAA " (taa-util/taa-year) "_Shave Charts_" scenario"_" (today)))

(defn nlist-label [scenario]
  (str "TAA " (taa-util/taa-year) "_1-n_" scenario "_" (today) ".txt"))

(defn nlist-table [old]
  (->> old
       tc/inner-join))

;;strip out Source, add SRC2 and Title and STR
;;emit xlsx.
(def bcd-flds
  [:SRC2 :SRC :TITLE :key :AC :NG :RC :phase
   :Scenario :dmetRA :dmetRC :RCunavailable :ACunavailable :STR])

(defn check-rows [& xs]
  (assert (->> xs (filter identity) (map tc/row-count) (apply =))
          "Row Counts NOT EQUAL"))

(defn clean-bcd [old-path new-path]
  (let [old (tc/dataset old-path {:key-fn keyword :separator "\t"})
        res (-> (tc/inner-join *ud* old [:SRC])
                (tc/select-columns bcd-flds)
                (tc/rename-columns {:TITLE :Title}))
        _ (io/hock new-path "tmp")
        _ (check-rows old res)]
    (tc/write! res new-path {:type :tsv})))

(def nlist-cols [:OML :SRC2 :SRC :Title :AC :NG :RC :RemainingScore
                 :RemainingExcess :Most-Stressful :STR])

(defn map-cols [m f ks]
  (->> ks
       (reduce (fn [acc k]
                 (assoc acc k (mapv f (acc k))))
               m)))

;;SRCs in should have decreasing OML as a function of AC supply.
(defn verify-oml [oml-data]
  (->>
   (for [[src xs] (group-by :SRC oml-data)]
     (let [sorted (sort-by (comp - :AC) xs)]
       (when-not
           (->> sorted
                (partition 2 1)
                (every? (fn [[l r]] (< (l :OML) (r :OML)))))
         [src :non-monotonic-oml])))
   (keep identity)
   seq))

(defn verify-excess [oml-data]
  (->>
   (for [[score xs] (group-by :Score oml-data)]
     (let [sorted (sort-by (comp - :Excess) xs)]
       (when-not
           (->> sorted
                (partition 2 1)
                (every? (fn [[l r]] (< (l :OML) (r :OML)))))
         [:score score :non-monotonic-oml-excess])))
   (keep identity)
   seq))

(defn verify [oml-data]
  (let [errs (vec
              (concat
               (verify-oml oml-data)
               (verify-excess oml-data)))]
    (when-not (empty? errs)
      (if (= *verify* :fail)
        (throw (ex-info (str "non-monotonicity detected: \n"
                             (clojure.string/join \newline errs)
                             "\nAborting.")
                        {:errs errs}))
        (println [:WARNING (str "non-monotonicity detected: \n"
                                (clojure.string/join \newline errs))])))))

;;we just clean nlist and rename charts.
(defn clean-nlist [old-path new-path]
  (let [{:strs [Combined]} (xl/xlsx->tables old-path)
        Combined (taa.util/table->dataset Combined)
        res (-> Combined
                tbl/keywordize-field-names
                taa.util/table->dataset
                (assoc :OML (range 1 (inc (tc/row-count
                                           Combined))))
                (map-cols long [:AC :NG :RC]))
        res (-> (tc/inner-join *ud* res [:SRC])
                (tc/select-columns nlist-cols)
                (tc/rename-columns {:RemainingScore :Score ;;legacy
                                    :RemainingExcess :Excess})
                (tc/map-rows (fn [{:keys [Score Excess]}] ;;change -1.1->0
                               {:Score (max Score 0)
                                :Excess (max Excess 0)}))
                (map-cols long [:STR]))
        _ (check-rows Combined res)
        _ (verify (u/records res))]
    (tc/write! res new-path {:type :tsv})))

;;quick check for expected map for rename-excursions.
(s/def ::release-config
  (s/keys :req-un [::root-path ::results-path ::release-path ::unit-detail ::nlist-spec]))

(defn rename-excursions [{:keys [root-path results-path release-path unit-detail] :as pipeline-opts}]
  (assert (s/valid? ::release-config pipeline-opts)
          "pipeline config missing one or more keys
          for :root-path :results-path :release-path :unit-detail :nlist-spec")
  (let [einfo   (->> (for [[id {:keys [label]}] (pipeline-opts :nlist-spec)]
                       [id (or label (name id))]) ;;default to using the same name as the excursion if no label.
                     (into {}))
        old-bcd (io/file-path results-path "bcd-all-clean.txt")
        new-bcd (io/file-path release-path "Combined_Bar Chart Data"
                              (str "TAA " (taa.util/taa-year) " Bar Chart Data_Combined_" (today)
                                   ".txt"))
        ud      (-> (tc/dataset unit-detail {:key-fn keyword})
                    (update :STR (fn [xs] (mapv long xs))))]
    (binding [*ud* ud]
      (println [:dumping new-bcd])
      (clean-bcd old-bcd new-bcd)
      (doseq [[e scenario-label] einfo]
        (let[_ (println [:processing [e scenario-label]])
             root-path (io/file-path results-path (name e))
             new-path  (io/file-path release-path scenario-label)
             old-nlist (io/file-path root-path (str (name e) "_one_n.xlsx"))
             new-nlist (io/file-path new-path (nlist-label scenario-label))
             ;;create the new folder.
             _ (io/hock (io/file-path new-path "info.txt") (str e))]
          ;;copy charts to new folder.
          (io/deep-copy
           (io/file-path root-path "charts")
           (io/file-path new-path (chart-label scenario-label)))
          (clean-nlist old-nlist new-nlist))))))

#_
(rename-excursions excursion-info)

;;rounding doesn't impact order here. it turns out rounding is monotonic too.
