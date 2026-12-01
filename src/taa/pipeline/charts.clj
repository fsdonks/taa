(ns taa.pipeline.charts)

;;Simple Chart Render
;;====================

;;Going this route, we only need the results file and a commensurate unit-detail
;;table. We can interactively render the ph3 branch shave charts pretty easily.
;;Invoking the following fn will pop up a browser window and display all the
;;vega plots for shave charts for each branch. This is useful for interactive
;;testing and analysis. As you will see, there are corresponding simplified
;;paths for just emitting the plots (you can also print them as a pdf from the
;;browser window semi-manually, but headless rendering is more desirable for
;;generating results since it requires no visual rendering or web browser).

;;TODO: excise, this is just a demo.  move to demo ns or something.
#_
(defn render-branch-test[]
  (let [dt (tc/dataset (rooted "results_21.txt")
                       {:key-fn keyword :separator \tab})
        ph3 (shave/phase-data dt default-unit-detail "phase3")
        opts {:title "Aggregated Modeling Results as Percentages of Demand"
              :subtitle
              (version "Conflict-Phase 3 Most Stressful Scenario")}]
    (oz/view! (-> ph3 (shave/branch-charts opts)))))


;;used for templating in rendered shave-charts.
;;TODO: maybe we have a central refrence for this?  So we have taa settings
;;ns or something for shared config so other processes can lookup template info
;;TODO: excise

;;TODO: Pack this in the spec.
;;(def taa-version "TAA 29-33") ;;This is wrong, needs to be something else.


;;Pull these into taa.utils

;;version function now keys to current year/day by default.
;;TODO: thread options into chartopts to deviate from this in the future
;;if we need to.
;;we should go by FY + 3.
(defn taa-year-range []
  (let [today         (clj-time.core/today)
        current-month (clj-time.core/month today)
        current-year  (clj-time.core/year  today)
        current       (if (>= current-month 10)
                        (+ current-year 1)
                        current-year)
        l     (+ current 3) ;;going off FY, we're 3 out.
        r     (+ l 4)
        lk    (subs (str l) 2)
        rk    (subs (str r) 2)]
    (str "TAA " lk "-" rk)))

(defn version
  ([txt] (version txt (taa-year-range)))
  ([txt taa-version] ;;append version/build data to plots.
   (str txt " (" taa-version " I " (clj-time.core/today) ")")))

;;TODO:
;;there's more stuff from release that deals with naming/bundling too.

;;You can interactively view subsets of the data using tablecloth to filter down
;;the bcd dataset or otherwise transform it prior to supplying to various shave chart operations.
;;As before, if you evaluate these commands they will provide interactive views of branch

;;charts for conflict and competition in the web browser.
;;If we want just emit all the typical shave charts, we can do so:
;;TODO: move, this supports the pipeline.
(defn emit-all-shave-charts
  ([chartroot bcd-data {:keys [scenarios] :as chart-opts}]
   (let [competition (io/file-path chartroot "/branch/competition")
         conflict (io/file-path chartroot "/branch/conflict")
         agg (io/file-path chartroot "branch-agg")
         scenario-label (if (seq scenarios)
                          (str "[" (clojure.string/join " " scenarios) "]")
                          "")
         _ (println [:scenario-label scenario-label])
         scenario (fn [x] (if (seq scenario-label)
                            (str x " " scenario-label)
                            x))]
     (-> bcd-data
         (tc/select-rows (fn [{:keys [phase]}] (= phase "comp1")))
         (shave/emit-branch-charts
          {:title "Aggregated Modeling Results as Percentages of Demand"
           :subtitle (-> "Campaigning" scenario version)
           :root competition}))
     (-> bcd-data
         (tc/select-rows (fn [{:keys [phase]}] (= phase "phase3")))
         (shave/emit-branch-charts
          {:title "Aggregated Modeling Results as Percentages of Demand"
           :subtitle (-> "Conflict-Phase 3 Most Stressful Scenario"
                        scenario version)
           :root conflict}))
     (-> bcd-data
         (tc/select-rows (fn [{:keys [phase]}] (= phase "phase3")))
         (shave/emit-agg-branch-charts
          {:title "Aggregated Modeling Results as Percentages of Demand"
           :subtitle (-> "Conflict-Phase 3 Most Stressful Scenario"
                        scenario version)
           :root agg}))
     (-> bcd-data
         (tc/select-rows (fn [{:keys [phase]}] (= phase "comp1")))
         (shave/emit-agg-branch-charts
          {:title "Aggregated Modeling Results as Percentages of Demand"
           :subtitle (-> "Campaigning" scenario version)
           :root agg}))))
  ([chartroot bcd-data]
   (emit-all-shave-charts chartroot bcd-data {})))

;;High level build task for shave-chart generation intended to be used in
;;a pipeline.
;;TODO: possibly unnecessary; right now it's the same as inputs-outputs-path and
;;root-path.....redundant.  maybe set default to be the script's directory or something.
(def default-chart-root root-path)

;;we allow a data-xf function to be provided, wherein
;;we can modify the bcd-data that goes down the pipeline to charting.
;;this lets us take e.g. a bcd-all, and selectively filter a subset of
;;records or cases prior to rendering. We are now polymorphic on the
;;bcd-or-path instead of just a path, allowing precomputed datasets to be
;;supplied and used idempotently.
;;TODO: move these out, supports the pipeline
(defn build-shave-charts
  ([chart-root bcd-or-path unit-detail-path chart-opts]
   (let [unit-detail (shave/read-unit-detail unit-detail-path)
         bcd-data (-> (u/as-dataset bcd-or-path)
                      (shave/barchart->src-charts unit-detail))]
     (emit-all-shave-charts chart-root bcd-data chart-opts)))
  ([chart-root bcd-or-path unit-detail-path]
   (build-shave-charts chart-root bcd-or-path unit-detail-path {})))

;;Note: we can get the same information from bcd.txt output as an alternative.
;;Both lead to the same end-state, but this variant supports rendering legacy
;;results if we need to (as per last year).
;;TODO: move to examples or something, not necessary here.
#_
(defn shave-test[]
  (let [bcd-path      (rooted "bcd_21.txt")
        unit-detail   (shave/read-unit-detail
                       (rooted "unit-detail.xlsx"))]
    (when-not (io/fexists? bcd-path) (bcds))
    (-> (tc/dataset bcd-path {:separator "\t" :key-fn keyword})
        (shave/barchart->src-charts unit-detail))))
