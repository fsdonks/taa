;;This is a port of the usage-test namespace using
;;identical input data with updated features from the
;;recent TAA pipeline development and refactoring.
;;It should serve as a reference example for a minimum
;;viable pipeline that performs a full TAA build.
(ns taa.pipeline-test
  (:require [taa [core :as core]
                 [capacity :as capacity]
                 [pipeline :as pipe]]
            [spork.util [io :as io]]))

;;note - original script assumed in-ns taa.core, so we are
;;slightly complicating this but meh.

;;This is the root path to our project.
;;tbd, change to resolve res.
(def inputs-outputs-path (io/file-path "./test/resources/usage"))

#_
(def src-str-branch  (io/file-path inputs-outputs-path "notional.xlsx"))

(def curr-supply-demand "notional.xlsx")

;;Nominal Phase Definitions
;;=========================
;;These correspond to the periods in a typical MARATHON periods worksheet/table.
;;They define the nominal phases we use to report results, and may not map 1:1
;;with the policy change periods (although they typically do).

;;Nominal phases will influence our results generated since they form the
;;sampling bins for demand fill,etc. These are an entirely post processing
;;phenomenon. 71 has different phase timings. Let's update this based on the
;;m4book build.

(def phases-AP
  [["comp1" 1 1334]
   ["phase1" 1335 1380]
   ["phase2" 1381 1425]
   ["phase3" 1426 1535]
   ["phase4" 1536 2315]
   ["comp2"  2316 3649]])

(def phases-BP
  [["comp1" 1 1334]
   ["phase1" 1335 1340]
   ["phase2" 1341 1345]
   ["phase3" 1346 1435]
   ["phase4" 1436 2315]
   ["comp2"  2316 3649]])

(def agenda-AP
  [;;Competition
   {:id  "Forward_Stationing" :type :fenced
    ;;infer that the following is to be merged.
    :Priority 1  :StartDay 1 :Duration 1334
    :Category "Forward" :SourceFirst "AC-MIN"
    :region "Forward"}

   ;;after forward and before rotational
   {:id "IRF" :type :rotational  :opts {:column "IRF"}
    :Priority 3 :StartDay 1 :Duration 1334}

   {:id "CRF" :type :rotational
    :Priority 4 :StartDay 1 :Duration 1334}

   {:id "Rotational" :type :rotational
    :Priority 5 :StartDay 1 :Duration 1334}

   ;;Conflict
   ;;cannibalization, legacy impl reads from RCAvailable if present and derives %, otherwise default
   {:id "RC NonBOG-War" :type :rc-unavailable  :opts {:column "RCAvailable"}
    :Priority 1 :StartDay 1335 :Duration 200}

   {:id "HD" :type :HD ;:source supply-demand
    :Priority 2 :StartDay 1335 :Duration 981 :SourceFirst "AC-MIN"}

   {:id "Alpha_Residual" :type :rotational ;:source supply-demand
    :Priority 3 :StartDay 1335 :Duration 981 :SourceFirst "AC-MIN"}

   {:id "Alpha" :type :FORGE   :opts {:separate-phase4? true}
    :Priority 4 :StartDay 1335 :Duration 981} ;;Duration is ignored, here for intent.

   ;;Return to Competition
   {:id  "Forward_Stationing" :type :fenced
    ;;infer that the following is to be merged.
    :Priority 1  :StartDay 2316 :Duration 1334
    :Category "Forward" :SourceFirst "AC-MIN"
    :region "Forward"}

   ;;after forward and before rotational
   {:id "IRF" :type :rotational  :opts {:column "IRF"}
    :Priority 3 :StartDay 2316 :Duration 1334}

   {:id "CRF" :type :rotational
    :Priority 4 :StartDay 2316 :Duration 1334}

   {:id "Rotational" :type :rotational
    :Priority 5 :StartDay 2316 :Duration 1334}])

;;TODO: Can we just allow a tables map?  defines project tables implicitly.
;;easy to mess with.
(def input-map-AP
  {:resources-root inputs-outputs-path
   :supp-demand-name curr-supply-demand
   :policy-map-name "policy_mappings.xlsx"
   ;;a default RC policy name
   :default-rc-policy "TAA22-26_RCSurge_Default_Composite_2529_AP"
   ;;an excursion name to prepend to output files
   :identifier "APDemo"
   ;;consolidated mapping of {id data} for resolving
   ;;agenda data when building demand records.
   ;;data may be any input coercable to a table (e.g., a file-path
   ;;a sheet-path, or in-memory representations like a sequence of records,
   ;;or spork.util.table.Table, a tech.v3.dataset.Dataset etc.)
   :agenda/sources {:default curr-supply-demand
                    "Alpha"  "FORGE_A.xlsx" ;;absolute or root-relative.
                    "Beta"   "FORGE_B.xlsx"}
   ;;the name of the agenda file that exists in the resource path
   :agenda/items    agenda-AP
   ;;apply this fn during the final phase of preprocessing to arbitrarily
   ;;transform project tables -> new tables.
   :table-xform/pre identity
   ;;the name of the base marathon file that exists in the resources path.
   :base-m4-name    "m4base.xlsx"
   ;;phases for results.txt
   :phases phases-AP
   :periods-name    "periods_AP.xlsx"    ;;DEPRECATION TARGET
   :parameters-name "parameters_AP.xlsx" ;;DEPRECATION TARGET

   ;;common SupplyVariation Config, we'll leave this alone for now.

   ;;compo lengths for rand-runs
   :compo-lengths {"AC" 960 "RC" 2010 "NG" 2010}
   ;;usually 30
   :reps 30
   ;;low bound on AC reductions, usually 0 (no AC inventory)
   :lower 0
   ;;Max AC growth.  Usually 1 (base inventory).
   :upper 1
   :upper-rc 1
   :lower-rc 1
   :min-distance 0
   ;;24 for TAA runs on our 2 fastest computers, 20 for other 2
   ;;use guess-physical-cores to try to allocate 1:1 thread per core. Adding more threads doesn't help
   ;;due to contention and diminishing returns.
   :threads (marathon.analysis.util/guess-physical-cores) ;24
   ;;include no demand should be false unless we are doing the 1-n RA runs.
   :include-no-demand true
   :merge-rc? true
   })

;;Deriving Additional Cases
;;=========================

;;So long as we supply the necessary information for case definition (e.g., a
;;valid input map) we can reuse the definitions in our input-map above as a
;;template and just modify what changed.

;;this changes.  since our conflict length is different, our timings
;;also change.  can we communicate this more easily?
(def agenda-BP
  (->> agenda-AP
       (keep (fn [{:keys [id]}]
               (not (#{"Alpha" "Alpha_Residual"} id))))
       (into [{:id "Beta_Residual" :type :rotational ;:source supply-demand
               :Priority 3 :StartDay 1335 :Duration 981 :SourceFirst "AC-MIN"}
              {:id "Beta" :type :FORGE   :opts {:separate-phase4? true}
               :Priority 4 :StartDay 1335 :duration 981}])))

;;In this case, everything is the same except for the phases, identifier, and
;;forge file to use:
(def input-map-BP
  (assoc input-map-AP
         :identifier "BP"
         :agenda/items agenda-BP))

(def weights
  {"comp1" 0.25
   "phase2" 0.125
   "phase3" 0.5
   "phase4" 0.125})

(def path-AP (core/m4-path input-map-AP "AP"))
(def path-BP (core/m4-path input-map-BP "BP"))

;;parent directory of our inputs, useful for building relative paths later.
;;this "should" be equivalent to (input-map-AP :resources-root) by convention.
(def root-path (io/parent-path path-AP))

;;we define case definitions as a map of {case {:keys [path input]}} where the
;;case key is a string identifier that typically matches the identifier key in
;;the input map, path is the path to the m4workbook built earlier, and input is
;;the in-memory input-map for the case.x
(def default-cases
  {"AP" {:path path-AP
         :input input-map-AP}
   "BP" {:path path-BP
         :input input-map-BP}})

#_
(def default-cases
  {"21" {:path path-21
         :input input-map-21}
   "23" {:path path-23
         :input input-map-23}
   "71" {:path path-71
         :input input-map-71}
   "73" {:path path-73
         :input input-map-73}})
;;Workbook Prep
;;=============

;;Compiles discrete m4 workbooks with demand, policy, supply settings derived
;;from the input-map and associated distinct input worksheets. This builds a
;;single artifact that can be run through typical capacity analysis (it will
;;include all SRCs by default though). This deterministic artifact will not have
;;random initial conditions; those are determined later in the pipeline when we
;;perform our design of experiment using supply variation, which other aspects
;;of the input-map will parameterize.

;;Note the useage of the *default-rc-ratio*.  This is an optional dynamic variable
;;that we can bind at build-time to define a global default for rc availability
;;assumptions (specifically how much of RC supply is absorbed by a proxy cannibalization
;;demand during conflict).  The current api makes it easy to perform sensistivity
;;analysis on this parameter by varying it and building different inputs that
;;can be fed into the rest of the pipeline.  For now, we just assume 50% if
;;no availability is specifically provided in the input data.
(defn build-case-inputs [case-map]
  (doseq [input-map  (->> case-map vals (map :input))]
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
;;:project->reps (constantly k) where k is an integer, or we
;;set our reps in the input-map under :reps, and turn off project->reps by
;;setting it to nil via
;;:project->reps nil
;;on the invocation.

;;little handle we can use to modify the pipeline.
;;useful for testing e.g. quick-reps.
(def ^:dynamic *rep-limit*)

;;currently dumps status output to ./random-out.txt
;;unless :run-site is :debug or :cluster, which print to console.
(defn run-cases [case-map & {:keys [rep-limit]}]
  (let [rep-limit (or rep-limit *rep-limit*)
        project->reps (if rep-limit
                        (constantly rep-limit)
                        taa.core/project->variable-reps)]
    (doseq [[case {:keys [path input]}] case-map]
      (println (str "Running " case))
      (core/taa-runs  path input :project->reps project->reps))))

;;Bar Chart Data (BCD)
;;===================

;;builds all BCD info for every results_{tag}.txt file, emits bcd_{cleanedtag}.txt
;;based on the legacy script, this will do an implicit coercion of {tag} where
;;tag = the scenario arg supplied, the resulting cleanedtag will be A, otherwise B.

;;This is currently a weak hardcoding that we probably should work around, but
;;it's consistent with the legacy script.

;;e.g., in the below case,
;;   results_AP.txt -> bcd_AP.txt, and in bcd_AP.txt, the :scenario field will be A
;;   results_BP.txt -> bcd_BP.txt, and in bcd_BP.txt, the :scenario field will be B

;;We do NOT currently cover arbitrary numbers of scenarios for naming, only <= 2.
;;One common use case is to separate multiple experiments (e.g. for sensitivity analysis)
;;into separate folders (e.g., with <= 2 scenarios each).  do-bcds and cat-bcds will
;;crawl from a root folder and compute all the path-relative bcd files as above,
;;with an added field showing the pathname.  Then cat-bcds will do the same - build
;;a concatenated bcd_all.txt from any child file with bcd_ in its prefix.  The final
;;bcd_all.txt will retain the pathname so it's possible to do aggregate analysis or
;;filtering.  One use case would be a root folder containing multiple children, where
;;each child corresponds to a workbook built with a different default-rc-ratio value.
;;Each child then (after performing supply variation runs) with multiple results.
;;The bcd functions will (if supplied with the parent directory), pick up all the children
;;and compute bcd's, and then the cat-bcds will (if supplied with the same parent)
;;concat them all into a file at the root folder.  The caller can trivially alter this
;;by pointing at a different folder structure.  This setup makes it easy to programatically
;;perform bulk experiments and sensitivity analyses, and then collect canonical results
;;for comparison.

;;See taapost.bcd/do-bcds for more information on the implementation. we assume
;;the first case in the case-map is the "base case", which will show generically
;;as "A" in the barchartdata output file, with any other case being "B" (legacy
;;assumption of only 2 cases...) note: in the legacy implementation, we had a
;;separate bcd for the max of the scenarios. we just compute that in memory now
;;from bcd_all.txt effectively. see taapost.shave/max-by-scenario, which used in
;;taapost.shave/barchart->src-charts, and barchart->phasedata

;;this is by convention in bcd/cat-bcds, where we expect to
;;dump the concatenated bcd-all file.
(def default-bcd-path (io/file-path root-path "bcd-all.txt"))

(defn build-bcds [case-map]
  (let [[case {:keys [input path]}] (-> case-map first)
        root-path (io/parent-path path)]
    (bcd/do-bcds root-path case)
    ;;Now that we have bcds, we'd like to concat them (this is the format FM expects),
    ;;so we have a simple function that does that:
    (bcd/cat-bcds root-path)))

;;Shave Charts
;;============

;;We now emit shave charts for each scenario.
;;The new shavechart pipeline actually provides the ability
;;to emit based purely on results and a unit_detail workbook,
;;or based on the legacy barchart data (bcd.txt) and a
;;unit_detail workbook.

;;We expect unit_detail to provide a table of [:SRC :TITLE :STR :BRANCH] fields,
;;and it's pretty permissive in how we get that.  Typically, we'll use
;;taapost.shave/read-unit-detail which leverages tableloth, and we point it
;;at a workbook where the first spreadsheet (typically a singleton sheet)
;;has those feeds in normal, contiguous table form.

;;We often have this information already provided from earlier inputs
;;from forge, hence the loose reference to unit_detail.  However, you can
;;use any worksheet that has this information in it, as long as we get
;;an association between SRC TITLE STR BRANCH, we're okay.
;;We might append that information to the base SupplyDemand worksheet and
;;just use that, or we can pull it in from another source.
;;Here we'll use the SRC baseline that we typically have on hand,
;;which should provide all the information out of the box.

;;Since this is typically shared information we'll just keep it global for now.
(def default-unit-detail-path (io/file-path root-path "SRC_STR_BRANCH.xlsx"))
(def default-unit-detail      (shave/read-unit-detail default-unit-detail))

;;Going this route, we only need the results file and a commensurate unit-detail
;;table.  We can interactively render the ph3 branch shave charts pretty easily.
;;Invoking the following fn will pop up a browser window and display all the
;;vega plots for shave charts for each branch.  This is useful for interactive
;;testing and analysis.  As you will see, there are corresponding simplified paths
;;for just emitting the plots (you can also print them as a pdf from the browser window
;;semi-manually, but headless rendering is more desirable for generating results since
;;it requires no visual rendering or web browser).

#_
(defn render-branch-test []
  (let [dt (tc/dataset (io/file-path root-path "results_AP.txt")
                       {:key-fn keyword :separator \tab})
        ph3 (shave/phase-data dt default-unit-detail "phase3")]
    (oz/view! (->  ph3 shave/branch-charts))))

;;You can interactively view subsets of the data using tablecloth to filter down
;;the bcd dataset or otherwise transform it prior to supplying to various shave chart operations.
;;As before, if you evaluate these commands they will provide interactive views of branch
;;charts for conflict and competition in the web browser.

;;If we want just emit all the typical shave charts, we can do so:
(defn emit-all-shave-charts
  [root-path bcd-data]
  (let [chartroot    (io/file-path root-path "charts")
        competition  (io/file-path chartroot "/branch/competition")
        conflict     (io/file-path chartroot "/branch/conflict")
        agg          (io/file-path chartroot "branch-agg")]
    (-> bcd-data
        (tc/select-rows (fn [{:keys [phase]}] (= phase "comp1")))
        (shave/emit-branch-charts {:title "Aggregated Modeling Results as Percentages of Demand"
                                   :subtitle "Campaigning"
                                   :root competition}))
    (-> bcd-data
        (tc/select-rows (fn [{:keys [phase]}] (= phase "phase3")))
        (shave/emit-branch-charts {:title "Aggregated Modeling Results as Percentages of Demand"
                                   :subtitle "Conflict-Phase 3 Most Stressful Scenario"
                                   :root conflict}))
    (-> bcd-data
        (tc/select-rows (fn [{:keys [phase]}] (= phase "phase3")))
        (shave/emit-agg-branch-charts {:title "Aggregated Modeling Results as Percentages of Demand"
                                       :subtitle "Conflict-Phase 3 Most Stressful Scenario"
                                       :root agg}))
    (-> bcd-data
        (tc/select-rows (fn [{:keys [phase]}] (= phase "comp1")))
        (shave/emit-agg-branch-charts {:title "Aggregated Modeling Results as Percentages of Demand"
                                       :subtitle "Campaigning"
                                       :root agg}))))

;;High level build task for shave-chart generation intended to be used in
;;a pipeline.
(def default-chart-root root-path)

(defn build-shave-charts [chart-root bcd-path unit-detail-path]
  (let [bcd-path    (io/file-path  bcd-path)
        unit-detail (shave/read-unit-detail unit-detail-path)
        bcd-data    (-> (tc/dataset bcd-path {:separator "\t" :key-fn keyword})
                        (shave/barchart->src-charts unit-detail))]
    (emit-all-shave-charts chart-root bcd-data)))

;;Note: we can get the same information from bcd.txt output as an alternative.
;;Both lead to the same end-state, but this variant supports rendering legacy
;;results if we need to (as per last year).
#_
(defn shave-test []
  (let [bcd-path     (io/file-path root-path "bcd_AP.txt")
        unit-detail  (shave/read-unit-detail
                      (io/file-path root-path "SRC_STR_BRANCH.xlsx"))]
    (when-not (io/fexists? bcd-path) (bcds))
    (-> (tc/dataset bcd-path {:separator "\t" :key-fn keyword})
        (shave/barchart->src-charts unit-detail))))

;;N-List
;;======

;;These are the weightings we use for nominal phases.  When we go to compute
;;the n-list product, the post processor is going to apply weighting to the expected
;;fill (e.g. demand met) depending on the phase weights here.  The result is a weighted
;;score that serves as a primary sorting criterion for the n-list.  The secondary criterion
;;is excess demand met (e.g. unused-but-available supply).

;;They're variable on purpose.
(def default-phase-weights
  {"comp1" 0.1
   "phase1" 0.1
   "phase2" 0.1
   "phase3" 0.25
   "phase4" 0.1
   "comp2" 0.1})

;;we use an nlist-spec to define how to label our stuff in the nlist
;;ultimately.  we encode multiple cases, e.g. A B etc., and for
;;each case there are local paths for the results and the input
;;m4book, e.g. results_ap.txt and m4_book_AP.txt
;;global parameters are merged in outside of the cases entry.
(def default-nlist-spec
  {:cases {"A" {:results (io/file-path root-path "results_AP.txt")
                :m4book  (io/file-path root-path "m4_book_BP.xlsx")}
           "B" {:results (io/file-path root-path "results_BP.txt")
                :m4book  (io/file-path root-path "m4_book_AP.xlsx")}}
   :phase-weights default-phase-weights
   :unit-detail   default-unit-detail-path
   :root   root-path})

;;helper function to unpack our nlist spec into the legacy
;;format make-one-n expects.
(defn unspec [{:keys [cases] :as spec}]
  (let [map-vals (fn [f m]
                    (reduce-kv (fn [acc k v] (assoc acc k (f v))) m m))]
  (-> spec
      (dissoc :cases)
      (assoc :results (map-vals :results cases)
             :m4books (map-vals :m4book cases)))))

(defn spit-nlist [nlist-spec]
  (let [{:keys [results m4books unit-detail phase-weights root]} (unspec nlist-spec)
        res   (nlist/make-one-n results m4books (or root ".")
                                phase-weights "one_n"
                                unit-detail {})]
    (->> (-> res nlist/simple-names  (tc/rename-columns (fn [k] (name k))))
         (xl/table->xlsx "res.xlsx" "results"))))

;;the complete all-in-one pipeline.
;;this composes all our prior functions to:
;;  for each case,
;;    build the taa inputs (m4book and friends),
;;    execute runs to get supply variation results
;;    generate unified bar chart data from results
;;    generate shave-charts for both cases from barchart data
;;    generate n-list workbook for both scenarios.

;;We provide a map of defaults for the stock taa-pipeline
;;function.
(def pipeline-defaults
  {:case-map    default-cases
   :nlist-spec  default-nlist-spec
   :unit-detail default-unit-detail-path
   :bcd-path    default-bcd-path
   :chart-root  default-chart-root})

(defn taa-pipeline
  ([] (taa-pipeline pipeline-defaults))
  ([{:keys [case-map nlist-spec unit-detail bcd-path chart-root]}]
   (build-case-inputs case-map) ;;build m4workbooks for each case.
   (run-cases  case-map)
   (build-bcds case-map)
   (build-shave-charts chart-root bcd-path unit-detail)
   (spit-nlist nlist-spec)))


;;Let's run the pipeline with a single rep, and print output
;;to the console instead of piping to random-out.txt
#_
(binding [*rep-limit* 1]
  (let [cases (zipmap (keys default-cases)
                      (->> default-cases vals (map (fn [m] (assoc-in m [:input :run-site] :debug)))))]
    (taa-pipeline (assoc pipeline-defaults :case-map cases))))

;;some other visualization API examples.
#_
(oz/view! (-> bcd2
              (tc/select-rows (fn [{:keys [phase]}] (= phase "phase3")))
              (shave/branch-charts {:title "Aggregated Modeling Results as Percentages of Demand"
                                    :subtitle "Conflict-Phase 3 Most Stressful Scenario"})))

#_
(oz/view! (-> bcd2
              (tc/select-rows (fn [{:keys [phase]}] (= phase "comp1")))
              (shave/branch-charts {:title "Aggregated Modeling Results as Percentages of Demand"
                                    :subtitle "Campaigning"})))

#_
(oz/view! (-> bcd2
              (shave/agg-branch-charts {:title "Aggregated Modeling Results as Percentages of Demand"
                                        :subtitle "Most Stressful Scenario By Branch"})))

;;does a single rep of capacity analysis
#_#_
(core/time-s (marathon.core/capacity-analysis path-AP))
(core/time-s (marathon.core/capacity-analysis path-BP))

;;Do only the RA variation with fixed rc for the 1-n list.
;;We are now doing variable reps according to the ra+rc inventory.
;;24 indicates the number of logical processors which shold match
;;what you have for you logical processors in task manager.
#_#_
(core/time-s (core/variable-rep-runs path-AP input-map-AP 1 (range 1) "ra" 24 false))
(core/time-s (core/variable-rep-runs path-BP input-map-BP 1 (range 1) "ra" 24 false))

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
 (core/variable-rep-runs path-AP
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
 (core/variable-rep-runs path-BP
                         (assoc input-map-BP
                                :transform-proj(capacity/supply-src-filter src-fixes true))
                         1
                         (range 1)
                         "ra-rc50_updates"
                         24
                         ;;false for no, don't do ra*rc
                         false))

(comment
;;This code is used to spit out results for each day where
;;we treat each day as an individual phase.
(defn daily-phases [[phase start end]]
  (for [day (range start (inc end))]
    [(str phase "-day_" day) day day]))

(def input-map-daily-comp1
  (assoc input-map-AP
         :phases (daily-phases (first phases-AP))
         :identifier "daily-comp1"
         :transform-proj
           (capacity/supply-src-filter #{"06455K100"} true)))

(def input-map-daily-phases-1-3-engbn
  (assoc input-map-AP
         :phases (daily-phases ["phases_1-3" 1335 1535])
         :identifier "daily-phases_1-3-engbn"
         :transform-proj
         (capacity/supply-src-filter #{"05435P200"} true)))

;;this code is for doing tsunami charts (OBE, see new version).


)

;;ex. automated version of Phase definitions, could be useful for other
;;usage scripts.
(comment
  (defn transform [start stop xs]
    (let [shifted  (->> xs
                        (mapv (fn [[k l r]] [k (+ l start) (+ r start)])))]
      (update shifted (dec (count shifted)) assoc 2 stop)))

  (def phases-AP
    (concat [["comp1" 1 1334]]
            (transform 1334 2315
                       (ff/processed-phases-from
                        (io/file-path inputs-outputs-path
                                      (-> forge-AP vals first))))
            [["comp2" 2316 3649]]))
  (def phases-BP
    (concat [["comp1" 1 1334]]
            (transform 1334 2315
                       (ff/processed-phases-from
                        (io/file-path inputs-outputs-path
                                      (-> forge-BP vals first))))
            [["comp2" 2316 3649]])))


(comment ;;wip for exploring projects.
  (require '[portal.api :as p])
  (def p (p/open {:app false})) ;;use the system browser
  (add-tap #'p/submit)
  ;;we can use tap> or p/submit to look at values in portal.
  (tap> input-map-AP)
  #_(p/submit input-map-AP)
  )
