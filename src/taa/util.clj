;;Keeping general utility functions here.
(ns taa.util
  (:require [spork.util.table :as tbl]
            [spork.util.excel.core :as xl]
            [spork.util [io :as io]]
            [clojure.string]
            [clj-time.core :as time]
            [tablecloth.api :as tc]))

;;move this to utils somewhere we know we'll be loaded.
;;I think taapost.util would do it.
(defn table->dataset [t]
  (if (instance? tech.v3.dataset.impl.dataset.Dataset t)
    t
    (->> (let [flds (tbl/table-fields t)
               cols (tbl/table-columns t)]
           (mapcat (fn [n] [(flds n) (cols n)]) (range (count flds))))
         (apply array-map)
         (tc/dataset))))

(defn records->string-name-table [recs]
  (->> (tbl/records->table recs)
       (tbl/stringify-field-names)))

(defn records->xlsx [wbpath sheetname recs]
  (->> (records->string-name-table recs)
       (xl/table->xlsx wbpath sheetname)))

(defn edta-supply-path
  [{:keys [resources-root identifier]}]
  (io/file-path resources-root (str "edta_supply-" identifier ".xlsx")))


;;helper for results labeling relative to day.
(defn today-mm-dd-yyyy []
  (let [td (time/today)]
    (clojure.string/join "-" [(time/month td) (time/day td) (time/year td)]  )))

;;version function now keys to current year/day by default.
;;TODO: thread options into chartopts to deviate from this in the future
;;if we need to.
;;we should go by FY + 3.
;;returns "XX-YY" relative to current FY
(defn taa-year []
  (let [today         (time/today)
        current-month (time/month today)
        current-year  (time/year  today)
        current       (if (>= current-month 10)
                        (+ current-year 1)
                        current-year)
        l     (+ current 3) ;;going off FY, we're 3 out.
        r     (+ l 4)
        lk    (subs (str l) 2)
        rk    (subs (str r) 2)]
    (str lk "-" rk)))

(defn version
  ([txt] (version txt (str "TAA " (taa-year))))
  ([txt taa-version] ;;append version/build data to plots.
   (str txt " (" taa-version " I " (time/today) ")")))
