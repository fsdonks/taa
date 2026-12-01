(ns taa.pipeline
  (:require [taa [core :as core]
             [capacity :as capacity]
             [requirements :as requirements]
             [demandanalysis :as analysis]
             [util :as taa-util]]
            [taapost [shave :as shave]
             [bcd : as bcd]
             [nlist :as nlist]
             [util : as u]]
            [marathon.analysis.random :as random]
            [demand_builder.forgeformatter :as ff]
            [spork.util [io :as io] [table :as tbl]]
            [tablecloth.api :as tc]
            [oz.core :as oz]
            [spork.util.excel.core :as xl]
            [clj-time.core :as time]
            [clojure.spec.alpha :as s]))

;;data org:

;;we don't need rename, we can construct it at release time.
;;if the nlist-spec has a label, we use that label to define the release name.

;;maybe we overload the nlist-spec and store 1 OR MORE specs there.
;;if it's a single nlist-spect then we coerce it to a multi-case map
;;with a singleton excursion (e.g. it can be projected onto a release target).

;; ::case-map
;; {:path  ::path-to-m4book
;;  :input ::input-map}

;; ::case-results-def

;; ::or :rooted-case-results    ::string
;;      :case-results-map {:results "results_{id}.txt"
;;                         :m4book   "m4_book_{id}.txt"
;;                         :bcd      "bcd_{id}.txt"}

;; ::excursion
;;  {:cases         :: {case-name ::case-results-def}
;;   :phase-weights :: {phase double} ;;default-phase-weights
;;   :unit-detail   ::  path-or-table ;;default-unit-detail-path
;;   :label         ::  ?string
;;   :root          ::  ::path}

;; ::nlist-spec
;; {::keyword ::excursion}


;;example.

;; {:nlist-spec
;;  {:only21 (assoc default-nlist-spec
;;                  :cases {"B1" (id->rooted-case "21")}
;;                  :label "Scenario B1")
;;   :only23 (assoc default-nlist-spec
;;                  :cases {"B3" (id->rooted-case "23")}
;;                  :label "Scenario B3")
;;   :max7121 (assoc default-nlist-spec
;;                   :label "Max of Scenario A1_B1")
;;   :max7321 (assoc default-nlist-spec
;;                   :cases {"A3" (id->rooted-case "73")
;;                           "B1" (id->rooted-case "21")}
;;                   :label "Max of Scenario A3_B1")
;;   :max7123 (assoc default-nlist-spec
;;                   :cases {"A1" (id->rooted-case "71")
;;                           "B3" (id->rooted-case "23")}
;;                   :label "Max of Scenario A1_B3")
;;   :max7323 (assoc default-nlist-spec
;;                   :cases {"A3" (id->rooted-case "73")
;;                           "B3" (id->rooted-case "23")}
;;                   :label "Max of Scenario A3_B3")
;;   :only23Malloy (assoc default-nlist-spec
;;                        :cases  {"B3-Malloy" (id->rooted-case "23-Malloy")}
;;                        :label "Scenario B3 Malloy RC")}}


;;little handle we can use to modify the pipeline.
;;useful for testing e.g. quick-reps.
(def ^:dynamic *rep-limit* nil)
(def ^:dynamic *root-path* nil)

;;convenience function to shorten path defs relative to root.
(defn rooted [& subpath]
  (assert (not (nil? *root-path*)) "expected taa.pipeline/*root-path* to be bound, it's nil!")
  (apply io/file-path *root-path* subpath))

;;Workbook Prep
;;=============
;;Compiles discrete m4 workbooks with demand, policy, supply settings derived
;;from the input-map and associated distinct input worksheets. This builds a
;;single artifact that can be run through typical capacity analysis (it will
;;include all SRCs by default though). This deterministic artifact will not have
;;random initial conditions; those are determined later in the pipeline when we
;;perform our design of experiment using supply variation, which other aspects
;;of the input-map will parameterize.

;;Note the useage of the *default-rc-ratio*. This is an optional dynamic
;;variable that we can bind at build-time to define a global default for rc
;;availability assumptions (specifically how much of RC supply is absorbcd by a
;;proxy cannibalization demand during conflict). The current api makes it easy
;;to perform sensitivity analysis on this parameter by varying it and building
;;different inputs that can be fed into the rest of the pipeline. For now, we
;;just assume 50% if no availability is specifically provided in the input data.
(defn build-case-inputs [case-map]
  (doseq [input-map (->> case-map vals (map :input))]
    (binding [capacity/*default-rc-ratio* 0.5] ;;let's assume this is wired for now.
      (capacity/preprocess-taa input-map))))

;;Basic Supply Variation Runs
;;===========================

;;We can use the new API to do a (relatively) quick 1-rep run. We use
;;the :project->reps option and supply a function of project->int which
;;indicates how many reps to do for a single design point. This allows a lot of
;;flexbility since we can use ANY function to determine variable reps based on
;;an M4 project map that corresponds to a design point for a supply variation
;;mixture.

;;If we supply nothing explicitly, then the default is to assume the variable
;;rep scheme defined in taa.core/project->variable-reps, which will perform
;;fewer replications for higher supply counts and vice versa.
;;If we want to use a static or fixed rep scheme (like do 30 reps for
;;everything) then we can either provide a function that does this, like
;;:project->reps (constantly k) where k is an integer, or we set our reps in the
;;input-map under :reps, and turn off project->reps by setting it to nil via
;;:project->reps nil
;;on the invocation.


;;currently dumps status output to ./random-out.txt
;;unless :run-site is :debug or :cluster, which print to console.
(defn run-cases [case-map & {:keys [rep-limit]}]
  (let [rep-limit (or rep-limit *rep-limit*)
        project->reps (if rep-limit
                        (constantly rep-limit)
                        taa.core/project->variable-reps)]
    (doseq [[case {:keys [path input]}] case-map]
      (println (str "Running" case))
      (core/taa-runs path input :project->reps project->reps))))

;;Bar Chart Data (BCD)
;;===================
;;builds all BCD info for every results_{tag}.txt file, emits bcd_{cleanedtag}.txt
;;based on the legacy script, this will do an implicit coercion of {tag} where
;;tag= the scenario arg supplied, the resulting cleanedtag will be A, otherwise B.
;;This is currently a weak hardcoding that we probably should work around, but
;;it's consistent with the legacy script. e.g., in the below case,

;;results_AP.txt -> bcd_AP.txt, and in bcd_AP.txt, the :scenario field will be A
;;results_BP.txt -> bcd_BP.txt, and in bcd_BP.txt, the :scenario field will be B

;;We do NOT currently cover arbitrary numbers of scenarios for naming, only <=
;;2. One common use case is to separate multiple experiments (e.g. for
;;sensitivity analysis) into separate folders (e.g., with<= 2 scenarios each).
;;do-bcds and cat-bcds will crawl from a root folder and compute all the
;;path-relative bcd files as above, with an added field showing the pathname.
;;Then cat-bcds will do the same - build a concatenated bcd_all.txt from any
;;child file with bcd_ in its prefix.

;;The final bcd_all.txt will retain the pathname so it's possible to do aggregate analysis or
;;filtering. One use case would be a root folder containing multiple children, where
;;each child corresponds to a workbook built with a different default-rc-ratio value.
;;Each child then (after performing supply variation runs) with multiple results.
;;The bcd functions will (if supplied with the parent directory), pick up all the children
;;and compute bcd's, and then the cat-bcds will (if supplied with the same parent)
;;concat them all into a file at the root folder. The caller can trivially alter this
;;by pointing at a different folder structure. This setup makes it easy to programatically
;;perform bulk experiments and sensitivity analyses, and then collect canonical results
;;for comparison.

;;See taapost.bcd/do-bcds for more information on the implementation. we assume
;;the first case in the case-map is the "base case'', which will show generically
;;as "A" in the barchartdata output file, with any other case being "B" (legacy
;;assumption of only 2 cases...)

;;note: in the legacy implementation, we had a
;;separate bcd for the max of the scenarios. we just compute that in memory now
;;from bcd_all.txt effectively. see taapost.shave/max-by-scenario, which used in
;;taapost.shave/barchart->src-charts, and barchart->phasedata

;;this is by convention in bcd/cat-bcds, where we expect to
;;dump the concatenated bcd-all file.

(defn build-bcds [case-map]
  (let [[case {:keys [input path]}] (-> case-map first)
        root-path (io/parent-path path)]
    (bcd/do-bcds root-path case)
  ;;Now that we have bcds, we'd like to concat them (this is the format FM expects),
  ;;so we have a simple function that does that:
  (bcd/cat-bcds root-path)))

;;Shave Charts
;;=========---
;;We now emit shave charts for each scenario.
;;The new shavechart pipeline actually provides the ability
;;to emit based purely on results and a unit_detail workbook,
;;or based on the legacy barchart data (bcd.txt) and a
;;unit_detail workbook.

;;We expect unit_detail to provide a table of [:SRC :TITLE :STR :BRANCH] fields,
;;and it's pretty permissive in how we get that. Typically, we'll use
;;taapost.shave/read-unit-detail which leverages tableloth, and we point it
;;at a workbook where the first spreadsheet (typically a singleton sheet)
;;has those feeds in normal, contiguous table form.

;;We often have this information already provided from earlier inputs
;;from forge, hence the loose reference to unit_detail. However, you can
;;use any worksheet that has this information in it, as long as we get
;;an association between SRC TITLE STR BRANCH, we're okay.
;;We might append that information to the base SupplyDemand worksheet and
;;just use that, or we can pull it in from another source.
;;Here we'll use the SRC baseline that we typically have on hand,
;;which should provide all the information out of the box.

;;If we want just emit all the typical shave charts, we can do so:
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
           :subtitle (-> "Campaigning" scenario taa-util/version)
           :root competition}))
     (-> bcd-data
         (tc/select-rows (fn [{:keys [phase]}] (= phase "phase3")))
         (shave/emit-branch-charts
          {:title "Aggregated Modeling Results as Percentages of Demand"
           :subtitle (-> "Conflict-Phase 3 Most Stressful Scenario"
                        scenario taa-util/version)
           :root conflict}))
     (-> bcd-data
         (tc/select-rows (fn [{:keys [phase]}] (= phase "phase3")))
         (shave/emit-agg-branch-charts
          {:title "Aggregated Modeling Results as Percentages of Demand"
           :subtitle (-> "Conflict-Phase 3 Most Stressful Scenario"
                        scenario taa-util/version)
           :root agg}))
     (-> bcd-data
         (tc/select-rows (fn [{:keys [phase]}] (= phase "comp1")))
         (shave/emit-agg-branch-charts
          {:title "Aggregated Modeling Results as Percentages of Demand"
           :subtitle (-> "Campaigning" scenario taa-util/version)
           :root agg}))))
  ([chartroot bcd-data]
   (emit-all-shave-charts chartroot bcd-data {})))

;;we allow a data-xf function to be provided, wherein
;;we can modify the bcd-data that goes down the pipeline to charting.
;;this lets us take e.g. a bcd-all, and selectively filter a subset of
;;records or cases prior to rendering. We are now polymorphic on the
;;bcd-or-path instead of just a path, allowing precomputed datasets to be
;;supplied and used idempotently.
(defn build-shave-charts
  ([chart-root bcd-or-path unit-detail-path chart-opts]
   (let [unit-detail (shave/read-unit-detail unit-detail-path)
         bcd-data (-> (u/as-dataset bcd-or-path)
                      (shave/barchart->src-charts unit-detail))]
     (emit-all-shave-charts chart-root bcd-data chart-opts)))
  ([chart-root bcd-or-path unit-detail-path]
   (build-shave-charts chart-root bcd-or-path unit-detail-path {})))

;;N-List
;;======

;;helper function to limit repetition of maps.
;;by convention, we specify a map of {:keys [results m4book bcd]}
;;for the case specification for a comparison case inside an nlist-spec.
;;This gets rather repetitive, particularly if we know everything is tied
;;to an :identifier entry in an input map, e.g. we'll get a map of
;;{:results "results_{id}.txt"
;; :m4book "m4_book_{id}.txt"
;; :bcd "bcd_{id}.txt"}

;;case-results
(defn id->case [id]
  {:results (format "results_%s.txt" id)
   :m4book  (format "m4_book_%s.xlsx" id)
   :bcd     (format "bcd_%s.txt" id)})

;;convenience function to allow us to transpose results
;;case specifications relative to a project root directory.
(defn id->rooted-case
  ([root id]
   (-> id
       id->case
       (update-vals (fn [v] (io/file-path root v)))))
  ([id] (id->rooted-case *root-path* id)))

;;when we define nlist specs, the for the :cases key,
;;we can infer that the case is rooted to the root-path
;;if it's not a map and it's a string.
;;so if we have {"A1" "71"},
;;then we'll see that the case-map is not a map, and we'll
;;infer a rooted case based on the pipeline definition.
;;this means merging in the parent map's information to fill
;;in the gaps for the case.

;;we use an nlist-spec to define how to label our stuff in the nlist
;;ultimately. we encode multiple cases, e.g. AB etc., and for
;;each case there are local paths for the results and the input
;;m4book, e.g. results_ap.txt and m4_book_AP.txt
;;global parameters are merged in outside of the cases entry.
#_
(def default-nlist-spec
  {:cases {"A1" (id->rooted-case "71")
           "B1" (id->rooted-case "21")}
   :phase-weights default-phase-weights
   :unit-detail   unit-detail-path
   :root          root-path})

;;helper function to unpack our nlist spec into the legacy
;;format make-one-n expects.
(defn unspec [{:keys [cases] :as spec}]
  (let [map-vals (fn [f m]
                   (reduce-kv (fn [ace k v] (assoc ace k (f v))) mm))]
    (-> spec
        (dissoc :cases)
        (assoc :results (map-vals :results cases)
               :m4books (map-vals :m4book cases)))))

(defn spit-nlist [nlist-spec]
  (let [{:keys [results m4books unit-detail
                phase-weights root case-name]}
         (unspec nlist-spec)
        res (nlist/make-one-n results m4books (or root ".")
                              phase-weights (or (and case-name (str
                                                                case-name "_one_n"))
                                                "one_n")
                              unit-detail {})]
    (->> (-> res nlist/simple-names (tc/rename-columns (fn [k] (name k))))
         (xl/table->xlsx "res.xlsx" "results"))))

;;the complete all-in-one pipeline.
;;this composes all our prior functions to:
;; for each case,
;;   build the taa inputs (m4book and friends),
;;   execute runs to get supply variation results
;;   generate unified bar chart data from results
;;   generate shave-charts for both cases from barchart data
;;   generate n-list workbook for both scenarios.

;;case-map and stuff have to be defined apriori.
(defn taa-pipeline
  [{:keys [case-map nlist-spec unit-detail bcd-path chart-root]}]
  (build-case-inputs case-map) ;;build m4workbooks for each case.
  (run-cases case-map)
  (build-bcds case-map)
  (build-shave-charts chart-root bcd-path unit-detail)
  (spit-nlist nlist-spec))

;;only build workbooks, don't do runs.
(defn taa-pipeline-pre
  [{:keys [case-map nlist-spec unit-detail bcd-path chart-root]}]
  (build-case-inputs case-map))

;;build m4workbooks for each case.
;;only do post processing based of existing workbooks and results.
(defn taa-pipeline-post
  [{:keys [case-map nlist-spec unit-detail bcd-path chart-root]}]
  (build-bcds case-map)
  (build-shave-charts chart-root bcd-path unit-detail)
  (spit-nlist nlist-spec))

;;for reference.

#_(def excursion->alpha {:71 "A" :21 "B" :73 "A3" :23 "B3"})

;;We actually have multiple n-list comparisons to do, so we capture them
;;here in some excursions. This is small enough we can just
;;inline them here.

;;If we have many cases, we could generate them programatically, but it's not
;;needed here. We also have the need for bcd filtering, where we want to draw on
;;a subset of the BCD data. We draw from 1 or more files though.

;;To address this, we allow specification of a bcd entry for each case. When we
;;go to compute shave charts, we will prefilter the bcd-all dataset and pass
;;that forward s.t. our shave charts are commensurate.

;;We also need to compute a chart label from the case names.
(def nlist-excursions
  {:only21
   (assoc default-nlist-spec
          :cases {"B1" (id->rooted-case "21")})
   :only23
   (assoc default-nlist-spec
          :cases
          {"B3" (id->rooted-case "23")})
   :max7121 default-nlist-spec
   :max7321
   (assoc default-nlist-spec
          :cases {"A3" (id->rooted-case "73")
                  "B1" (id->rooted-case "21")})
   :max7123
   (assoc default-nlist-spec
          :cases {"A1" (id->rooted-case "71")
                  "B3" (id->rooted-case "23")})
   :max7323
   (assoc default-nlist-spec
          :cases {"A3" (id->rooted-case "73")
                  "B3" (id->rooted-case "23")})})

(defn sanitize-bcd-all
  [bcd-all-path excursions
   & {:keys [out-path] :or
      {out-path "bcd-all-clean.txt"}}]
  (let [emap (->> (for [[casename {:keys [cases]}] excursions
                        [label {:keys [results]}] cases]
                    [(-> (io/fname (io/file results))
                         (clojure.string/replace "results" "bcd"))
                     label])
                  (into{}))
        parent (io/parent-path bcd-all-path)
        keyfn (fn [{:keys [SRC AC NG RC phase Scenario]}]
                (str SRC AC NG RC (nth phase 0) Scenario))
        _ (println emap)]
    (-> (tc/dataset bcd-all-path {:separator "\t" :key-fn keyword})
        (tc/map-rows (fn [{:keys [Scenario source] :as r}]
                       (let [new-seen (emap source)
                             new-key (keyfn (assoc r :Scenario new-seen))]
                         {:Scenario new-seen
                          :key new-key})))
        (tc/write! (io/file-path parent "bcd-all-clean.txt")
                   {:file-type :tsv}))))

;;we currently extract this from SupplyDemand from fm.
;;we could pull in from an m4book ... might be smarter to do that but meh.
(defn get-src->compos [supplydemand-path]
  (->> (-> supplydemand-path
           xl/xlsx->tables
           (get "SupplyDemand")
           tbl/keywordize-field-names
           tbl/table-records)
       (reduce (fn [ace {:keys [SRC RA ARNG USAR]}]
                 (assoc ace SRC {:AC (long RA) :NG (long ARNG) :RC (long
                                                                    USAR)}))
               {})))

;;This should be optional, and dependent on our input-map actually...
(defn unpack-rc-nlist [src->compos target]
  (let [tbls-in (xl/xlsx->tables target)
        new-tbls (->> tbls-in
                      (reduce-kv (fn [acc k t]
                                   (let [t (tbl/keywordize-field-names t)
                                         flds (tbl/table-fields t)]
                                     (->> t
                                          tbl/table-records
                                          (map (fn [{:keys [SRC NG RC] :as  r}]
                                                 (let [compos (src->compos SRC)]
                                                   (assoc r :NG (compos :NG)
                                                          :RC (compos :RC)))))
                                          (tbl/records->table)
                                          (tbl/select-fields flds)
                                          tbl/stringify-field-names)
                                          (assoc acc k))) {}))]
    (io/delete-file-recursively target)
    (xl/tables->xlsx target new-tbls)))

;;reverts our rc supply into rc/ng.
(defn unpack-rc-bcd [src->compos target]
  (-> target
      (tc/dataset {:separator "\t" :key-fn keyword})
      (tc/map-rows (fn [{:keys [SRC NG RC] :as r}]
                     (let [compos (src->compos SRC)]
                       {:NG (compos :NG) :RC (compos :RC)})))
      (tc/write! target {:file-type :tsv})))

;;need to add our str vals to our n-lists, this helps.
#_
(def src->str (->> (xl/xlsx->tables unit-detail)
                   vals
                   first
                   tbl/keywordize-field-names
                   tbl/table-records
                   (reduce (fn [ace {:keys [SRC STR]}]
                             (assoc ace SRC (long STR))) {})))

;;Meta

;;We have multiple cases here.
;;We need to generate multiple n-lists.
;;Multiple bcd's.
;;Multiple shave-charts.
;;Also need to expand the supply records for compo2/3 for the BCDs too ...
;;dump results into @root-path/case_case-name
;;we'll prep multiple folders here:
;;  one for each excursion
;;  @root-path/case_{case-name}
;;inside we'll have the relevant output files for that case

(defn post-process-excursions [bcd-path unit-detail excursions
                               & {:keys [root]
                                  :or {root @root-path}}]
;;we assume we already built bcd-all.txt from all our runs for now.
  (let [src->compos (get-src->compos (io/file-path @root-path
                                                   curr-supply-demand))
        (unpack-re-bcd src->compos bcd-path)
        _ (sanitize-bcd-all bcd-path excursions)
        cleaned-bcd-path (rooted "bcd-all-clean.txt")
        bcd-data (u/as-dataset cleaned-bcd-path)
        derive-bcd-filter (fn [{:keys [cases]}]
                            (->> cases
                                 vals
                                 (map#(->% :bcd io/file io/fname))
                                 set))]
    (doseq [[case-name spec] excursions]
      (let [nm (name case-name)
            excursion-dir (io/file-path root nm)
            _ (io/hock (io/file-path excursion-dir "info.txt") case-name)
            chart-root (io/file-path excursion-dir "charts")
            source-filter (derive-bcd-filter spec)
            case-bcd-data (tc/select-rows bcd-data
                                          (fn [{:keys [source]}]
                                            (source-filter source)))
            case-labels (->> spec :cases keys vec)
            _ (assert (not (empty? case-labels)))]
        (spit-nlist (assoc spec :case-name nm :root excursion-dir))
        (unpack-rc-nlist src->compos
                         (io/file-path excursion-dir (str nm "_one_n.xlsx")))
        (build-shave-charts chart-root case-bcd-data unit-detail
                            {:scenarios case-labels})))))

;;ex.
#_
(post-process-excursions (rooted "bcd-all.txt") default-unit-detail-path
                         nlist-excursions)

(defn post-process-excursions-nlists [excursions
                                      & {:keys [root]
                                         :or {root @root-path}}]
  ;;we assume we already built bcd-all.txt from all our runs for now.
  (let [src->compos (get-src->compos (io/file-path @root-path
                                                   curr-supply-demand))]
    (doseq [[case-name spec] nlist-excursions]
      (let [nm (name case-name)
            excursion-dir (io/file-path root nm)
            _ (io/hock (io/file-path excursion-dir "info.txt") case-name)
            chart-root (io/file-path excursion-dir "charts")]
        (spit-nlist (assoc spec :case-name nm :root excursion-dir))
        (unpack-rc-nlist src->compos
                         (io/file-path excursion-dir (str nm "_one_n.xlsx")))))))
#_
(post-process-excursions-nlists (rooted "bcd-all.txt")
                                default-unit-detail-path nlist-excursions)

;;limits post-proc path to doing just the charts...
;;ideally we have gated steps that compose together so we can do subtasks
;;from prior input....this is too much copy/paste
(defn post-process-excursions-charts
  [bcd-path unit-detail excursions
   & {:keys [root] :or {root @root-path}}]
  ;;we assume we already built bcd-all.txt from all our runs for now.
  (let [src->compos (get-src->compos (io/file-path @root-path
                                                   curr-supply-demand))
        (unpack-rc-bcd src->compos bcd-path)
        _ (sanitize-bcd-all bcd-path excursions)
        cleaned-bcd-path (rooted "bcd-all-clean.txt")
        bcd-data (u/as-dataset cleaned-bcd-path)
        derive-bcd-filter (fn [{:keys [cases]}]
                            (->> cases
                                 vals
                                 (map #(-> % :bcd io/file io/fname))
                                 set))]
    (doseq [[case-name spec] excursions]
      (let [nm (name case-name)
            excursion-dir (io/file-path root nm)
            _ (io/hock (io/file-path excursion-dir "info.txt") case-name)
            chart-root (io/file-path excursion-dir "charts")
            source-filter (derive-bcd-filter spec)
            case-bcd-data (tc/select-rows bcd-data
                                          (fn [{:keys [source]}]
                                            (source-filter source)))
            case-labels (->> spec :cases keys vec)
            _ (assert (not (empty? case-labels)))]
        (build-shave-charts chart-root case-bcd-data unit-detail
                            {:scenarios case-labels})))))

#_
(post-process-excursions-charts (rooted "bcd-all.txt")
                                default-unit-detail-path nlist-excursions)



;;We actually have multiple n-list comparisons to do, so we capture them
;;here in some excursions. This is small enough we can just
;;inline them here.

;;If we have many cases, we could generate them programatically, but it's not
;;needed here. We also have the need for bcd filtering, where we want to draw on
;;a subset of the BCD data. We draw from 1 or more files though.

;;To address this, we allow specification of a bcd entry for each case. When we
;;go to compute shave charts, we will prefilter the bcd-all dataset and pass
;;that forward s.t. our shave charts are commensurate.

;;TODO: pending spec
;;::nlist-excursions ::<any-nlist-spec>

;;TODO: maybe define a with-defaults function that can clean this up
;;even further, eliminate the asso default-nlist-spec blah.

;;We also need to compute a chart label from the case names.
(def nlist-excursions
  {:only21 (assoc default-nlist-spec
                  :cases {"B1" (id->rooted-case "21")}
                  :label "Scenario B1")
   :only23 (assoc default-nlist-spec
                  :cases {"B3" (id->rooted-case "23")}
                  :label "Scenario B3")
   :max7121 (assoc default-nlist-spec
                   :label "Max of Scenario A1_B1")
   :max7321 (assoc default-nlist-spec
                   :cases {"A3" (id->rooted-case "73")
                           "B1" (id->rooted-case "21")}
                   :label "Max of Scenario A3_B1")
   :max7123 (assoc default-nlist-spec
                   :cases {"A1" (id->rooted-case "71")
                           "B3" (id->rooted-case "23")}
                   :label "Max of Scenario A1_B3")
   :max7323 (assoc default-nlist-spec
                   :cases {"A3" (id->rooted-case "73")
                           "B3" (id->rooted-case "23")}
                   :label "Max of Scenario A3_B3")})


;;can we build this easily?
;;root-path is known.  results-path is variable.
;;unit-detail is variable.
;;release-path is variable.
(def release-cfg
  {:root-path    (io/file-path "~/OneDrive - DoD365-Sec/Documents/taa2933")
   :results-path (io/file-path root-path    "results-3-12-2026")
   :unit-detail  (io/file-path root-path    "unit-detail.xlsx")
   :release-path (io/file-path results-path "release")})

;;so a full release-pipeline setup looks like.

;;Meta

;;We have multiple cases here.
;;We need to generate multiple n-lists.
;;Multiple bcd's.
;;Multiple shave-charts.
;;Also need to expand the supply records for compo2/3 for the BCDs too ...
;;dump results into root-path/case_case-name
;;we'll prep multiple folders here:
;;  one for each excursion
;;  root-path/case_{case-name}
;;inside we'll have the relevant output files for that case

;;simplified (inferred rooted-cases, merged root defaults in nlist spec, no need for
;;assoc etc.):

;;TODO: allow inferring file paths
(def simplest-pipeline-example
  {:case-map {"21" {:path path-21
                    :input input-map-21}
              "23" {:path path-23
                    :input input-map-23}
              "71" {:path path-71
                    :input input-map-71}
              "73" {:path path-73
                    :input input-map-73}
              "23-Malloy" {:path path-23-RC-Malloy
                           :input input-map-23-RC-Malloy}}
   :nlist-spec  {:only21  {:cases {"B1"  "21"}
                           :label "Scenario B1"}
                 :only23  {:cases {"B3" "23"}
                           :label "Scenario B3"}
                 :max7121 {:cases {"A1"  "71"
                                   "B1" "21"}
                           :label "Max of Scenario A1_B1"}
                 :max7321 {:cases {"A3" "73"
                                   "B1" "21"}
                           :label "Max of Scenario A3_B1"}
                 :max7123 {:cases {"A1"  "71"
                                   "B3"  "23"}
                           :label "Max of Scenario A1_B3"}
                 :max7323 {:cases {"A3"  "73"
                                   "B3"  "23"}
                           :label "Max of Scenario A3_B3"}
                 :only23Malloy {:cases  {"B3-Malloy" "23-Malloy"}
                                :label "Scenario B3 Malloy RC"}}
   :phase-weights default-phase-weights
   :unit-detail   default-unit-detail-path ;;seems redundant?!
   :bcd-path      (io/file-path root-path "bcd.txt")
   :chart-root    (io/file-path root-path "rcharts")
   :root-path     root-path ;;could be inferred, dunno.
   :results-path  results-path
   :release-path  release-path})

;;collates all the actual scripting we did
;;TODO: fix unit-detail-path resolution.
;;Maybe rename these closer to build tasks. like prep, execute,
;;post-process, release, where release -> prep, execute, post-process
(defn release-pipeline [{:keys [case-map release-opts unit-detail root-path] :as pipeline-cfg}]
  (binding [*root* root-path]
    (build-case-inputs case-map)
    (run-cases         case-map)
    (build-bcds        case-map)
    (post-process-excursions (rooted "bcd-all.txt") unit-detail rc-excursions)
    ;;this does a lot of work to clean and release stuff, not just rename.
    (taa.release/rename-excursions pipeline-cfg)))


(defn round-vals [t]
  (let [orig (tbl/table-fields t)]
    (->> t
         tbl/table-records
         (map (fn [r]
                (reduce-kv
                 (fn [acc k v]
                   (assoc ace k
                          (if (number? v)
                            (long (Math/round (double v)))
                            0))) r r)))
         tbl/records->table
         (tbl/select-fields orig))))



(comment
;;TODO: make this a reality, can we elide id->rooted-case?
;;if :cases is not a case-map, we infer it's an id for a rooted case
#_
(def nlist-excursions
  (derive-excursions  default-nlist-spec
   {:only21 {:cases {"B1" "21"}
             :label "Scenario B1"}
    :only23 {:cases {"B3" "23"}
             :label "Scenario B3"}
    :max7121 {:cases {"A1" "71"
                      "B1" "21"}
              :label "Max of Scenario A1_B1"}
    :max7321 {:cases {"A3" "73"
                      "B1" "21"}
              :label "Max of Scenario A3_B1"}
    :max7123 {:cases {"A1" "71"
                      "B3" "23"}
              :label "Max of Scenario A1_B3"}
    :max7323 {:cases {"A3" "73"
                      "B3" "23"}
              :label "Max of Scenario A3_B3"}}))

#_#_#_#_
(def root-path    (io/file-path "~/OneDrive - DoD365-Sec/Documents/taa2933"))
(def results-path (io/file-path root-path    "results-3-12-2026"))
(def unit-detail  (io/file-path root-path    "unit-detail.xlsx") )
(def release-path (io/file-path results-path "release"))
  )

;;Examples
(comment
  ;;TODO: make these examples portable outside of the pipeline ns.
  (def default-bcd-path (rooted "bcd-all.txt"))

  ;;Since this is typically shared information we'll just keep it global for now.
  (def default-unit-detail-path (rooted "unit-detail.xlsx"))

  (def default-unit-detail
    (shave/read-unit-detail default-unit-detail-path))

  ;;High level build task for shave-chart generation intended to be used in
  ;;a pipeline.
  (def default-chart-root @root-path)


  ;;we define case definitions as a map of {case {:keys [path input]}} where the
  ;;case key is a string identifier that typically matches the identifier key in
  ;;the input map, path is the path to the m4workbook built earlier, and input is
  ;;the in-memory input-map for the case.

  (def default-cases
    {"21" {:path path-21
           :input input-map-21}
     "23" {:path path-23
           :input input-map-23}
     "71" {:path path-71
           :input input-map-71}
     "73" {:path path-73
           :input input-map-73}})

  ;;These are the weightings we use for nominal phases. When we go to compute
  ;;then-list product, the post processor is going to apply weighting to the expected
  ;;fill (e.g. demand met) depending on the phase weights here. The result is a weighted
  ;;score that serves as a primary sorting criterion for the n-list. The secondary criterion
  ;;is excess demand met (e.g. unused-but-available supply).

  ;;They're variable on purpose.

  (def default-phase-weights
    {"comp1" 0.125
     "phase1" 0.0
     "phase2" 0.125
     "phase3" 0.5
     "phase4" 0.125
     "comp2" 0.125})

  ;;TODO: eliminate id->rooted-case, infer as rooted unless an absolute path is present.
  (def default-nlist-spec
    {:cases {"A1" (id->rooted-case "71")
             "B1" (id->rooted-case "21")}
     :phase-weights default-phase-weights
     :unit-detail   unit-detail-path
     :root          root-path})

  ;;We provide a map of defaults for the stock taa-pipeline
  ;;function.
  (def pipeline-defaults
    {:case-map default-cases
     :nlist-spec default-nlist-spec
     :unit-detail default-unit-detail-path
     :bcd-path default-bcd-path
     :chart-root default-chart-root})

  ;;this is the base case for our runs.
  (def pipeline-base
    {:case-map (select-keys default-cases ["21" "71"])
     :nlist-spec default-nlist-spec
     :unit-detail default-unit-detail-path
     :bcd-path default-bcd-path
     :chart-root default-chart-root})

  ;;Let's run the pipeline with a single rep, and print output
  ;;to the console instead of piping to random-out.txt
  (binding [*rep-limit* 1]
    (let [cases (zipmap (keys default-cases)
                        (->> default-cases vals
                             (map (fn [m] (assoc-in m
                                                    [:input :run-site] :debug)))))]
      (taa-pipeline (assoc pipeline-defaults :case-map cases))))

  ;;rendering demo.
  
  ;;Going this route, we only need the results file and a commensurate unit-detail
  ;;table. We can interactively render the ph3 branch shave charts pretty easily.
  ;;Invoking the following fn will pop up a browser window and display all the
  ;;vega plots for shave charts for each branch. This is useful for interactive
  ;;testing and analysis. As you will see, there are corresponding simplified
  ;;paths for just emitting the plots (you can also print them as a pdf from the
  ;;browser window semi-manually, but headless rendering is more desirable for
  ;;generating results since it requires no visual rendering or web browser).

  (defn render-branch-test []
    (let [dt (tc/dataset (rooted "results_21.txt")
                         {:key-fn keyword :separator \tab})
          ph3 (shave/phase-data dt default-unit-detail "phase3")
          opts {:title "Aggregated Modeling Results as Percentages of Demand"
                :subtitle
                (taa-util/version "Conflict-Phase 3 Most Stressful Scenario")}]
      (oz/view! (-> ph3 (shave/branch-charts opts)))))

;;You can interactively view subsets of the data using tablecloth to filter down
;;the bcd dataset or otherwise transform it prior to supplying to various shave chart operations.
;;As before, if you evaluate these commands they will provide interactive views of branch

;;charts for conflict and competition in the web browser.
  )


;;interesting active use cases for debugging junk, shows how trivial
;;it is to mess with projects.

;;check out landing craft detachment.
;;saw an error pop somewhere in the supply reduction experiments.
#_
(def input-map-71-mdc
  (assoc input-map-21
         :timeline-name "timeline 7.xlsx"
         :phases phases-71
         :vignettes vignettes-7
         :identifier "71-MDC"
         :forge-files forge-71
         :periods-name "periods_21_23_71.xlsx"))


#_
(def mdc-cases
  {"71-MDC" {:path (io/file-path @root-path "m4_book_71-MDC.xlsx")
             :input input-map-71-mdc}})

#_
(def results-srcs
  (->> (for [pth ["results_21.txt" "results_71.txt"
                  "results 23.txt" "results_73.txt"]]
         (->
          (tc/dataset (io/file-path @root-path pth)
                      {:separator "\t" :key-fn keyword})
          (assoc :Source pth)))
       (apply tc/concat)))

#_
(->> results-srcs
     tech.v3.dataset/mapseq-reader
     (group-by (juxt :SRC :AC :RC :phase :Source))
     (map (fn [[[SRC AC RC Phase Source] xs]]
            (let [expected (taa.core/rep-count (+ AC RC))]
              {:Source Source :SRC SRC :AC AC :RC RC :Phase Phase :Reps
               (count xs)
               :Expected expected
               :Missing (- expected (count xs))})))
     (tbl/paste-records!))

;;useful repcount QA function
;;TODO: move to QA ns.
#_
(defn check-reps [results]
  (->>  results
        tech.v3.dataset/mapseq-reader
        (group-by (juxt :SRC :AC :RC :phase :Source))
        (map (fn [[[SRC AC RC Phase Source] xs]]
               (let [expected (taa.core/rep-count (+ AC RC))]
                 {:Source Source :SRC SRC :AC AC :RC RC :Phase Phase :Reps
                  (count xs)
                  :Expected expected
                  :Missing (- expected (count xs))})))
        (filter (fn [{:keys [Missing]}] (> Missing 0)))))




;;RC Availability Junk
;;====================

;;Addendum for RC availability exploration case.
;;How do we derive a single case and generate new data for TAA?
;;We need to derive a run from 23 that uses SupplyDemandv3_RC_Malloy
;;and an nlist spec, only23.

;;assume SupplyDemand_v3_RC_Malloy.xlsx has updated values for
;;RCAvailable column.

;;Derive a new case.
(comment 
  (def input-map-23-RC-Malloy
    (assoc input-map-23
           :identifier "23-Malloy"
           :supp-demand-name "SupplyDemand_v3_RC_Malloy.xlsx"))

  ;;just run the new case.
  (def path-23-RC-Malloy (core/m4-path input-map-23 "23-Malloy"))

  (def rc-pipe
    {:case-map {"23-Malloy"
                :path path-23-RC-Malloy
                :input input-map-23-RC-Malloy}
     :nlist-spec {:cases {"23-Malloy-only" (id->rooted-case "23-Malloy")}
                  :phase-weights default-phase-weights
                  :unit-detail default-unit-detail-path
                  :root        root-path}
     :unit-detail default-unit-detail-path ;;seems redundant?!
     :bcd-path   (io/file-path root-path "bcd-rc.txt")
     :chart-root (io/file-path root-path "rcharts")})

  ;;builds m4_book_23-Malloy.xlsx
  #_
  (taa-pipeline-pre rc-pipe)
  ;;actual marathon runs, normally not directly invoked, but here we staged 1.
  #_
  (run-cases (rc-pipe :case-map))
  #_
  (build-bcds (rc-pipe :case-map))

  (def rc-excursions
    {:only23
     (assoc default-nlist-spec
            :cases {"B3" (id->rooted-case "23")})
     :only23Malloy
     (assoc default-nlist-spec
            :cases  {"B3-Malloy" (id->rooted-case "23-Malloy")})})
  #_
  (post-process-excursions (rooted "bcd-all.txt")
                           default-unit-detail-path rc-excursions)

  #_
  (taa.release/rename-excursions
   (select-keys taa.release/excursion-info [:only23 :only23Malloy]))

  ;;collates all the actual scripting we did
  (defn doit []
    (taa-pipeline-pre rc-pipe)
    (run-cases (rc-pipe :case-map))
    (build-bcds (rc-pipe :case-map))
    (post-process-excursions (rooted "bcd-all.txt")
                             default-unit-detail-path rc-excursions)
    ;;expects results-malloy, this is lame patch
    (taa.release/rename-excrusions
     (select-keys taa.release/excursion-info [:only23 :only23Malloy]))))

;;Which SRCs do we suspect being impacted by RC availability changes?
;;Condition is primarily conflict demand > AC

;;aux function, this should be in TMD or tablecloth....


;;more QA junk.
#_
(defn wb->datasets [path {:keys [sheets] :as opts}]
  (let []))

#_
(defn rc-sensitive [sd]
  (-> sd
      (tc/dataset {:key-fn keyword})
      (tc/map-rows (fn [{:keys [FORGE_DPS_23 DPS_2_Residual_Posture
                                HomelandDefense RA RC RCAvailable RCAvailableOLD]}]
                     (let [dtot (+ FORGE_DPS_23 DPS_2_Residual_Posture HomelandDefense)
                           sold (+ RA RCAvailableOLD)
                           snew (+ RA RCAvailable)]
                       (if (zero? dtot)
                         {:rc-reliant false
                          :ac-percent 1.0
                          :fill-old 1.0
                          :fill-new 1.0}
                         {:rc-reliant (< RC dtot)
                          :ac-percent (double (/ RA dtot))
                          :fill-old   (double (/ sold dtot))
                          :fill-new   (double (/ snew dot))}))))
      (tc/map-columns :fill-change [:fill-new :fill-old] -)
      (tc/map-columns :av-change   [:RCAvailable :RCAvailableOLD] -)
      (tc/select-rows (fn [{:keys [RCAvailable RCAvailableOLD]}]
                        (not= RCAvailable RCAvailableOLD)))
      (tc/order-by [:rc-reliant :ac-percent :fill-change]
                   [:desc       :asc        :asc])))



;;OBE/Extraneous
;;--------------
;;some other visualization API examples.

(comment 
#_
(oz/view! (-> bcd2
              (tc/select-rows (fn [{:keys [phase]}] (= phase "phase3")))
              (shave/branch-charts {:title "Aggregated Modeling Results as Percentages of Demand"
                                    :subtitle "Conflict-Phase 3 Most Stressful Scenario"})))
#_
(oz/view! (-> bcd2
              (tc/select-rows (fn [{:keys [phase]}] (= phase "compl")))
              (shave/branch-charts {:title "Aggregated Modeling Results as Percentages of Demand"
                                    :subtitle "Campaigning"})))

#_
(oz/view! (-> bcd2
              (shave/agg-branch-charts {:title "Aggregated Modeling Results as Percentages of Demand"
                                        :subtitle "Most Stressful Scenario By Branch"})))

)



;;TODO: update this to use the new stuff, get off of the ass
;;variable-rep-runs api.


;;if you only want to run some SRCS for the 1-n list, do this:
#_
(def src-fixes
  #{"44335K000"
    "10633P000"})

#_
(def big-srcs
  #{"10557KC00"
    "27523KC00"
    "19463P200"
    "09547KB10"
    "10557KB00"
    "55508KA00"
    "41750K000"})

;;redo ra supply variation for 1-n runs
#_
(core/time-s
 (core/variable-rep-runs path-2P
                         (assoc input-map-AP
                                :transform-proj (capacity/supply-src-filter src-fixes true))
                         1
                         (range 1)
                         "ra-rc50_updates"
                         24
                         ;;false for no, don't do ra*rc
                         false))
#_
(core/time-s
 (core/variable-rep-runs path-7P
                         (assoc input-map-BP
                                :transform-proj (capacity/supply-src-filter
                                                 1
                                                 (range 1)
                                                 "ra-rc50_updates"
                                                 24
                                                 ;;false for no, don't do ra*rc
                                                 false))
                         src-fixes true))






;;we define case definitions as a map of {case {:keys [path input]}} where the
;;case key is a string identifier that typically matches the identifier key in
;;the input map, path is the path to the m4workbook built earlier, and input is
;;the in-memory input-map for the case.

;;We need tighter terminology, since these specify a path to a workbook to generate,
;;and an input-map that specifies how to build the workbook.
;;When used with the taa pipeline, it also specifies how to resolve paths for building results.


;;the complete all-in-one pipeline.
;;this composes all our prior functions to:
;; for each case,
;;   build the taa inputs (m4book and friends),
;;   execute runs to get supply variation results
;;   generate unified bar chart data from results
;;   generate shave-charts for both cases from barchart data
;;   generate n-list workbook for both scenarios.

;;We provide a map of defaults for the stock taa-pipeline
;;function.

;;TODO: pipeline spec
(def pipeline-defaults
  {:case-map default-cases
   :nlist-spec default-nlist-spec
   :unit-detail default-unit-detail-path
   :bcd-path default-bcd-path
   :chart-root default-chart-root})

;;this is the base case for our runs.
;;TODO: elide this.
(def pipeline-base
  {:case-map    (select-keys default-cases ["21" "71"])
   :nlist-spec  default-nlist-spec
   :unit-detail default-unit-detail-path
   :bcd-path    default-bcd-path
   :chart-root  default-chart-root}) ;;TODO: replace default-chart-root here.

;;TODO: yank the pipeline definition out into separate ns.

;;TODO: change the pipeline to allow pieces to be skipped or stop.
;;simple idea is to allow user-defined functions to get passed in.
(defn taa-pipeline
  ([] (taa-pipeline pipeline-defaults))
  ([{:keys [case-map nlist-spec unit-detail bcd-path chart-root]}]
   (build-case-inputs case-map) ;;build m4workbooks for each case.
   (run-cases case-map)
   (build-bcds case-map)
   (build-shave-charts chart-root bcd-path unit-detail)
   (spit-nlist nlist-spec)))

;;only build workbooks, don't do runs.
(defn taa-pipeline-pre
  ([] (taa-pipeline-pre pipeline-defaults))
  ([{:keys [case-map nlist-spec unit-detail bcd-path chart-root]}]
   (build-case-inputs case-map)))

;;build m4workbooks for each case.
;;only do post processing based of existing workbooks and results.
(defn taa-pipeline-post
  ([] (taa-pipeline-post pipeline-defaults))
  ([{:keys [case-map nlist-spec unit-detail bcd-path chart-root]}]
   (build-bcds case-map)
   (build-shave-charts chart-root bcd-path unit-detail)
   (spit-nlist nlist-spec)))


;;Workbook Prep
;;=============
;;Compiles discrete m4 workbooks with demand, policy, supply settings derived
;;from the input-map and associated distinct input worksheets. This builds a
;;single artifact that can be run through typical capacity analysis (it will
;;include all SRCs by default though). This deterministic artifact will not have
;;random initial conditions; those are determined later in the pipeline when we
;;perform our design of experiment using supply variation, which other aspects
;;of the input-map will parameterize.

;;Note the useage of the *default-rc-ratio*. This is an optional dynamic
;;variable that we can bind at build-time to define a global default for rc
;;availability assumptions (specifically how much of RC supply is absorbcd by a
;;proxy cannibalization demand during conflict). The current api makes it easy
;;to perform sensitivity analysis on this parameter by varying it and building
;;different inputs that can be fed into the rest of the pipeline. For now, we
;;just assume 50% if no availability is specifically provided in the input data.
;;In default TAA input for SupplyDemand, we will typically have an explicit RCAvailable
;;column that is used to infer this value empirically.

;;TODO: read and bind default-rc-ratio from the input map etc.
(defn build-case-inputs [case-map]
  (doseq [input-map (->> case-map vals (map :input))]
    (binding [capacity/*default-rc-ratio* 0.5] ;;let's assume this is wired for now.
      (capacity/preprocess-taa input-map))))

(def rc-excursions
  {:only21 (assoc default-nlist-spec
                   :cases {"B1" (id->rooted-case "21")}
                   :label "Scenario B1")
    :only23 (assoc default-nlist-spec
                   :cases {"B3" (id->rooted-case "23")}
                   :label "Scenario B3")
    :max7121 (assoc default-nlist-spec
                    :label "Max of Scenario A1_B1")
    :max7321 (assoc default-nlist-spec
                    :cases {"A3" (id->rooted-case "73")
                            "B1" (id->rooted-case "21")}
                    :label "Max of Scenario A3_B1")
    :max7123 (assoc default-nlist-spec
                    :cases {"A1" (id->rooted-case "71")
                            "B3" (id->rooted-case "23")}
                    :label "Max of Scenario A1_B3")
    :max7323 (assoc default-nlist-spec
                    :cases {"A3" (id->rooted-case "73")
                            "B3" (id->rooted-case "23")}
                    :label "Max of Scenario A3_B3")
   :only23Malloy (assoc default-nlist-spec
                        :cases  {"B3-Malloy" (id->rooted-case "23-Malloy")}
                        :label "Scenario B3 Malloy RC")})

;;more customized pipeline example.
;;complete release pipeline example.
{:case-map {"21" {:path path-21
                  :input input-map-21}
            "23" {:path path-23
                  :input input-map-23}
            "71" {:path path-71
                  :input input-map-71}
            "73" {:path path-73
                  :input input-map-73}
            "23-Malloy" {:path path-23-RC-Malloy
                         :input input-map-23-RC-Malloy}}
 ;;can probably allow users to push stuff in here and it'll get merged in
 ;;if the nlist-spec doesn't provide it.
 :nlist-spec  {:only21  (assoc default-nlist-spec
                               :cases {"B1" (id->rooted-case "21")}
                               :label "Scenario B1")
               :only23  (assoc default-nlist-spec
                               :cases {"B3" (id->rooted-case "23")}
                               :label "Scenario B3")
               :max7121 (assoc default-nlist-spec
                               :label "Max of Scenario A1_B1")
               :max7321 (assoc default-nlist-spec
                               :cases {"A3" (id->rooted-case "73")
                                       "B1" (id->rooted-case "21")}
                               :label "Max of Scenario A3_B1")
               :max7123 (assoc default-nlist-spec
                               :cases {"A1" (id->rooted-case "71")
                                       "B3" (id->rooted-case "23")}
                               :label "Max of Scenario A1_B3")
               :max7323 (assoc default-nlist-spec
                               :cases {"A3" (id->rooted-case "73")
                                       "B3" (id->rooted-case "23")}
                               :label "Max of Scenario A3_B3")
               :only23Malloy (assoc default-nlist-spec
                                    :cases  {"B3-Malloy" (id->rooted-case "23-Malloy")}
                                    :label "Scenario B3 Malloy RC")}
 :phase-weights default-phase-weights
 :unit-detail   default-unit-detail-path ;;seems redundant?!
 :bcd-path      (io/file-path root-path "bcd.txt")
 :chart-root    (io/file-path root-path "rcharts")
 :root-path     root-path ;;could be inferred, dunno.
 :results-path results-path
 :release-path release-path}
