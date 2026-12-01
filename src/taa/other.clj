;;This is a dumping ground for consolidating features I built out
;;in 29-33 so we have something akin to tools.build for taa.
(ns taa.other)
;;Architecture Commentary
;;=======================

;;We have lots of top-level definitions.  The operating method
;;here is to assume we have a runtime script (e.g. a clj file like usage.clj)
;;and that the user can invoke load-file or evaluate the script interactively
;;at runtime.  This implies we have access to runtime eval (or similar, maybe
;;using SCI), where we retain complete flexiblity/open world assumptions that
;;prohibit deploying with stuff like native-image or other closed-world environments.

;;top-level defs help to create reproducibility though, and are probably okay to
;;assume we have the ability to leverage our stuff.  If we need a static closed-world
;;variant, we could bundle SCI instead of a JIT'd repl environment.

;;We're very much - by convention - scripting a bit.  This requires anyone
;;using this setup to also script if they want to modify stuff, or understand
;;where to inject/update data.  The approach is powerful (of course), but
;;also lacking validation/cohesion that a build system (or build tooling from a
;;library) could provide.  They (clojure core) make an argument in preference
;;of the scripted approach, coupled with tools.build to bundle the more common
;;tasks but allow arbitrary customization of builds in your build.clj script
;;(with a far better language than bash).

;;can we do something similar (in m4 + nightcode) with the builder/project
;;wizard?  just create a new taa template with configs stubbed out?
;;couple that with a validation pass to guard against improper use of the template?
;;then add help/docs/references/wizards to help update the script?

;;generic runtime patch, might be empty.  check with devs.
(load-file (io/file-path inputs-outputs-path "patch.clj"))

;;Legacy commentary from conditioning "raw" input data.
;;Note: in our emergent taxonomy, this is really along the
;;lines of deriving primitive inputs from raw sponsor data.

;;This is useful information, but extraneous to the immediate
;;task at hand.  Can we provide a simply available reference
;;that users can refer to, or inject this as part of a template?

;;Even better, can we automate this stuff?

;;How to prep input data
;;======================

;;modifications to SupplyDemand
;;Unhide Columns and delete the hidden columns because they include N/As
;;You won't be able to load an Excel workbook that includes N/As
;;Copy and paste everything as values!
;;Search and replce #N/A values to blanks
;;Delete top rows before table headers.
;;Replace newlines in the headers search for Ctrl+J and replace
;;with a blank string.
;;Rename SupplyDemand worksheet in SupplyDemand workbook accordingly.
;;Make Sure OITitle column is called UNTDS
;;Make sure RCAvailable is named as such OR calculate 50% RC Availability
;;(no rounding preferred) or join with variable RC.

;;Delete all worksheets except for SupplyDemand
;;Rename Strength to STR
;;Delete Camp Forward RC for 27-31 per ferguson
;;FORGE Files:
;;Delete all worksheets except SRC_By_Day in FORGE files.
;;merge Airborne IBCT into leg IBCT
;;Make sure all Strength values aren't blank (set to 0 if necessary)
;;Those are all of the steps needed to prep the input data.
;;--------------------------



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


;;Since this is typically shared information we'll just keep it global for now.
;;TODO: eliminat this and point to src-str-br or vice versa (or ideally, point to
;;agumented SupplyDemand data.
(def default-unit-detail-path (rooted "unit-detail.xlsx"))
(def default-unit-detail
  (shave/read-unit-detail default-unit-detail-path))

;;helper function to pull in our worksheet/table for SRC TITLE STR BRANCH info.
;;This isn't special....
#_
(defn read-unit-detail [path]
  (-> (tc/dataset path {:key-fn keyword})
      (tc/select-columns [:SRC :TITLE :STR :BRANCH])))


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

;;TODO:Move, this is a utility function for the taa-pipeline
;;process.
(defn build-bcds [case-map]
  (let [[case {:keys [input path]}] (-> case-map first)
        root-path (io/parent-path path)]
    (bcd/do-bcds root-path case)
  ;;Now that we have bcds, we'd like to concat them (this is the format FM expects),
  ;;so we have a simple function that does that:
  (bcd/cat-bcds root-path)))

;;NList
;;=====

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

(defn post-process-excursions [bcd-path unit-detail excursions
                               & {:keys [root]
                                  :or {root root-path}}]
;;we assume we already built bcd-all.txt from all our runs for now.
  (let [src->compos (get-src->compos (io/file-path root-path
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
                                         :or {root root-path}}]
  ;;we assume we already built bcd-all.txt from all our runs for now.
  (let [src->compos (get-src->compos (io/file-path root-path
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
(post-process-excursions-nlists (rooted "bcd-all.txt") nlist-excursions)

;;limits post-proc path to doing just the charts...
;;ideally we have gated steps that compose together so we can do subtasks
;;from prior input....this is too much copy/paste
(defn post-process-excursions-charts
  [bcd-path unit-detail excursions
   & {:keys [root] :or {root root-path}}]
  ;;we assume we already built bcd-all.txt from all our runs for now.
  (let [src->compos (get-src->compos (io/file-path root-path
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


;;TODO: we can yank this out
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

;;little handle we can use to modify the pipeline.
;;useful for testing e.g. quick-reps.
;;HACK:This is kind of OBE, we didn't use this.

;;TODO: revamp into a limited-rep API, or fold into case definitions
;;somehow.  this is too low-level and should be excised.

;;TODO: can we pick this up from input-map?
;;right now, we don't respect the local :reps variable
;;from the input, e.g. that's overridden by :project->reps.
;;Think about how to wire that in.
(def ^:dynamic *rep-limit* nil)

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
