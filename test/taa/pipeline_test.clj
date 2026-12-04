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

(def agenda-AP
  [;;Competition
   {:id  "Forward Stationing" :type :fenced
    ;;infer that the following is to be merged.
    :Priority 1  :StartDay 1 :Duration 1334
    :Category "Forward" :SourceFirst "NOT-RC"
    :region :forward    :compo  :ac} ;;ac|rc|ng for now.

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
    :Priority 2 :StartDay 1335 :Duration 981 :SourceFirst "NOT-AC-MIN"}

   {:id "Alpha_Residual" :type :rotational ;:source supply-demand
    :Priority 3 :StartDay 1335 :Duration 981 :SourceFirst "NOT-RC-MIN"}

   {:id "Alpha" :type :FORGE   :opts {:separate-phase4? true}
    :Priority 4 :StartDay 1335 :Duration 981} ;;Duration is ignored, here for intent.

   ;;Return to Competition
   {:id  "Forward Stationing" :type :fenced
    ;;infer that the following is to be merged.
    :Priority 1  :StartDay 2316 :Duration 1334
    :Category "Forward" :SourceFirst "NOT-RC"
    :region :forward    :compo  :ac}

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
   :identifier "AP"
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
   :bin-forward? true ;;TODO: static check for this if :fenced are present, or infer.
   })

;;Deriving Additional Cases
;;=========================

(def phases-BP
  [["comp1" 1 1334]
   ["phase1" 1335 1340]
   ["phase2" 1341 1345]
   ["phase3" 1346 1435]
   ["phase4" 1436 2315]
   ["comp2"  2316 3649]])

;;So long as we supply the necessary information for case definition (e.g., a
;;valid input map) we can reuse the definitions in our input-map above as a
;;template and just modify what changed.

;;In this case, conflict length is the same, so we don't have changes to other
;;events.
(def agenda-BP
  (->> agenda-AP
       (filter (fn [{:keys [id]}]
                 (not (#{"Alpha" "Alpha_Residual"} id))))
       (into [{:id "Beta_Residual" :type :rotational ;:source supply-demand
               :Priority 3 :StartDay 1335 :Duration 981 :SourceFirst "NOT-RC-MIN"}
              {:id "Beta" :type :FORGE   :opts {:separate-phase4? true}
               :Priority 4 :StartDay 1335 :duration 981}])))

;;In this case, everything is the same except for the phases, identifier, and
;;forge file to use:
(def input-map-BP
  (assoc input-map-AP
         :identifier "BP"
         :agenda/items agenda-BP))

;;TODO: we should validate phase weights and phases, make sure nothing
;;missing or throw a warning.  It'll throw an exception in nlist when we go to
;;compute scores instead of silently leaving a missing value/0
(def default-phase-weights
  {"comp1"  0.125
   "phase1" 0.0
   "phase2" 0.125
   "phase3" 0.5
   "phase4" 0.125
   "comp2"  0.125})

;;slightly explicit, we could inline these but meh.
(def path-AP (core/m4-path input-map-AP "AP"))
(def path-BP (core/m4-path input-map-BP "BP"))

;;parent directory of our inputs, useful for building relative paths later.
;;this "should" be equivalent to (input-map-AP :resources-root) by convention.
(def root-path         (io/parent-path path-AP))
(def results-path      (io/file-path root-path    "results" #_(pipe/daily-results)))
(def unit-detail-path  (io/file-path root-path "SRC_STR_BRANCH.xlsx")) ;;same file for now
(def release-path      (io/file-path results-path "release"))

;;we define case definitions as a map of {case {:keys [path input]}} where the
;;case key is a string identifier that typically matches the identifier key in
;;the input map, path is the path to the m4workbook built earlier, and input is
;;the in-memory input-map for the case.

;;specification for a typical fleshed out pipeline
;;definition.
;;Big concepts: any keys in the top-level map will be merged in as
;;defaults for the nlist-specs.
(def simplest-pipeline-example
  {:root-path     root-path ;;could be inferred, dunno.
   :phase-weights default-phase-weights
   :unit-detail   unit-detail-path ;;used for SRC STR TITLE BRANCH
   ;;optional, inferred if not supplied.
   ;;:supply-demand
   ;;:supp-demand-name
   ;;default root/"bcd.txt" path to concat perf data.
   :bcd-path      (io/file-path root-path "bcd.txt")
   ;;default root/charts    path to store charts data
   :chart-root    (io/file-path root-path "charts")
   ;;default root/results-recent path to store sanitized results
   :results-path  results-path
   ;;default root/release/ path to copy release files for xfer
   :release-path  release-path
   ;;case definitions for path to m4workbooks and inputmaps
   :case-map {"AP" {:path path-AP
                    :input input-map-AP}
              "BP" {:path path-BP
                    :input input-map-BP}}
   :nlist-spec  {:maxAPBP  {:cases {"A3"  "AP"
                                    "B3"  "BP"}
                            :label "Max of Scenario A3_B3"}
                 :onlyAP  {:cases {"A3" "AP"}
                           :label "Scenario A1"}
                 :onlyBP  {:cases {"B3" "BP"}
                           :label "Scenario B3"}}})

;;full pipeline invocation, soup-to-nuts
#_
(pipe/taa-pipeline simplest-pipeline-example)

;;full pipeline, 1 rep, warn verification level.
#_
(binding [taa.pipeline.release/*verify* :warn
          taa.pipeline/*rep-limit* 1]
  (pipe/taa-pipeline simplest-pipeline-example))

(comment
  ;;let's test out the pipeline.

  (def ignore (constantly nil))
  ;;just build the workbooks...
  (with-redefs [;pipe/build-case-inputs ignore
                pipe/run-cases  ignore
                pipe/build-bcds ignore
                pipe/post-process-excursions ignore
                pipe/pack-results ignore
                taa.pipeline.release/rename-excursions ignore]
    (pipe/taa-pipeline simplest-pipeline-example))

  (with-redefs [pipe/build-case-inputs ignore
                ;pipe/run-cases  ignore
                pipe/build-bcds ignore
                pipe/post-process-excursions ignore
                pipe/pack-results ignore
                taa.pipeline.release/rename-excursions ignore
                ]
    (binding [pipe/*rep-limit* 1]
      (pipe/taa-pipeline simplest-pipeline-example)))

  (with-redefs [pipe/build-case-inputs ignore
                pipe/run-cases  ignore
                ;pipe/build-bcds ignore
                pipe/post-process-excursions ignore
                pipe/pack-results ignore
                taa.pipeline.release/rename-excursions ignore]
    (pipe/taa-pipeline simplest-pipeline-example))

  (with-redefs [pipe/build-case-inputs ignore
                pipe/run-cases  ignore
                pipe/build-bcds ignore
                ;pipe/post-process-excursions ignore
                pipe/pack-results ignore
                taa.pipeline.release/rename-excursions ignore
                ]
    (pipe/taa-pipeline simplest-pipeline-example))

  (with-redefs [pipe/build-case-inputs ignore
                pipe/run-cases  ignore
                pipe/build-bcds ignore
                pipe/post-process-excursions ignore
                ;pipe/pack-results ignore
                taa.pipeline.release/rename-excursions ignore
                ]
    (pipe/taa-pipeline simplest-pipeline-example))

  ;;with low reps we might be non-monotonic results due to
  ;;noisy excess stats / sensitivity.
  ;;we can lower our verification for this stage.
  (with-redefs [pipe/build-case-inputs ignore
                pipe/run-cases  ignore
                pipe/build-bcds ignore
                pipe/post-process-excursions ignore
                pipe/pack-results ignore
                ;taa.pipeline.release/rename-excursions ignore
                ]
    (binding [taa.pipeline.release/*verify* :warn]
      (pipe/taa-pipeline simplest-pipeline-example)))

  ;;full pipeline, 1 rep, warn verification level.
  (binding [taa.pipeline.release/*verify* :warn
            taa.pipeline/*rep-limit* 1]
    (pipe/taa-pipeline simplest-pipeline-example))
  )
