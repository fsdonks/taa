;;This namespace is used to preprocess TAA inputs and do TAA runs
;;using inputs like those specified in the accompanying usage.clj.
(ns taa.capacity
  (:require [spork.util [table :as tbl] [general :as general]
                        [clipboard :as board]]
            [clojure.java.io :as java.io]
            [spork.util.io :as io]
            [spork.util.excel [docjure :as doc]
             [core :as xl]]
            [demand_builder.m4plugin :as plugin]
            [demand_builder.forgeformatter :as ff]
            [marathon.analysis.random :as random]
            [marathon.analysis :as a]
            [taa.scoring :as score]
            [taa.util :as util]
            [taa.agenda :as agenda]
            [marathon.processing.pre :as pre]
            [marathon.ces.core :as core]
            [marathon.ces.fill.scope :as scope]
            [proc.supply :as supply]
            [m4peer.core :as peer]
            ))

;;indicate that we should load resources from the jar as opposed to
;;the file system
(def ^:dynamic *testing?* false)
;;;;;;;;;;;;;;;;;;;;;;;;;
;;utility functions
(defn columns->records
  "Given a sequenc of records, keep all fields specified by a
  flds sequence and put remaining
  field values into a new column name by k and each remaining
  field key into a column named by fld.
  Assume that each record has the same fields."
  [recs flds k fld]
  (mapcat (fn [r] (let [baser (select-keys r flds)
                        nfs (apply dissoc r (keys baser))]
                    (if (> (count nfs) 0)
                      (for [[key v] nfs]
                        (assoc baser k v
                               fld (name key)))
                      [r] ) ) ) recs) )

(defn paste-ordered-records!
  "Pastes a sequence of records, xs, to the clipboard as a string
  that assumes
  xs are records in a tabdelimited table."
  [xs order]
  (board/paste! (tbl/table->tabdelimited (tbl/order-fields-by
                                          order
                                          (tbl/records->table
                                           xs)))))

(defn round-to
  "rounds a number, n to an integer number of (num) decimals"
  [num n]
  (read-string (format (str "%." num "f") (float n))))

;;coerce a map to keyword keys.
(defn keyword-keys [m]
  (reduce-kv (fn [acc k v]
               (assoc acc (keyword k) v)) {} m))

;;coerce a map to string keys.
(defn string-keys [m]
  (reduce-kv (fn [acc k v]
               (assoc acc (cond (string? k) k
                                (keyword? k) (subs (str k) 1)
                                :else (str k))
                      v)) {} m))

;;looser variant of spork.util.table/order-fields-by
(defn align-fields-by [orderfunc tbl]
  (let [fieldmap       (tbl/table->map tbl)
        ordered-fields (general/align-by orderfunc (tbl/table-fields tbl))]
    (reduce (fn [newtbl fld] (tbl/conj-field [fld (get fieldmap fld)] newtbl))
            tbl/empty-table ordered-fields)))

;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;
;;demand building tools
(def nonbog-record {:Vignette "RC_NonBOG-War"
                    :Type "DemandRecord"
                    :Category "NonBOG-RC-Only"
                    :Overlap 45
                    :SourceFirst "NOT-AC-MIN"
                    :Operation "RC_NonBOG-War"
                    :Enabled "TRUE"
                    :Demandindex "l"
                    :Priority 4
                    (keyword "Title 10_32") 10
                    :Quantity nil
                    :SRC nil
                    :DemandGroup "RC_NonBOG-War"
                    :OITitle "unnecessary"})

(defn idaho-record [name]
  (assoc nonbog-record
                         :Vignette name
                         :Category "NonBOG"
                         :Operation name
                         :SourceFirst "NOT-AC-MIN"
                         :Priority 1
                         :DemandGroup name))

(defn branch-average [src-unavail]
  (let [groups ( group-by ( fn [[src unavail]] ( subs src 0 2)) src-unavail)]
    ( into {} (map ( fn [ [ group rs] ] 
                    [ group (/ ( reduce + (map second rs) ) 
                                       ( count rs) ) ] ) groups) ) ) )

(defn get-unavailability
  "Returns a percent of RC unavailable for an SRC if that SRC exists
  in the unavailable map.  Else, look for a five-digit SRC match (this
  should probably be 5-digit average).  Else, look for a branch
  average.  Else, return the average RC unavailability across all
  SRCs."
  [src {:keys [unavails unavails-5 unavails-branch unavail-overall]}]
  (if-let [u (unavails src)]
    u
    (if-let [u (unavails-5 (subs src 0 5))]
      u
      (if-let [u (unavails-branch (subs src 0 2))]
        u
        unavail-overall))))

(defn idaho+cannibal-recs
  [src-rcsupply src-war-idaho src-unavails {:keys [phases
                                                  cannibal-start
                                                  cannibal-end
                                                  idaho-start
                                                  idaho-end
                                                  idaho-name]}]
  (let [[_ cannibal-start-t _]
        (first (filter (fn [[phase-name]]
                         (= phase-name cannibal-start)) phases))
        [_ _ cannibal-end-t]
        (first (filter (fn [[phase-name]]
                         (= phase-name cannibal-end)) phases))
        [_ idaho-start-t _]
        (first (filter (fn [[phase-name]]
                         (= phase-name idaho-start)) phases))
        [_ _ idaho-end-t]
        (first (filter (fn [[phase-name]]
                         (= phase-name idaho-end)) phases))]
    (->> (for [[src supply] src-rcsupply
               :let [unavail-percent (get-unavailability src
                                                         src-unavails)
                     ;;rounding availability down, would be Math/ceil here
                     unavail (random/cannibal-quantity unavail-percent
                                                       supply)
                     diff (- unavail (if-let [h (src-war-idaho src)]
                                       h
                                       0))
                     ;;We used to use the cannibalized supply for idaho
                     ;;Now we assume that the unavailable
                     ;;number cannot be used for idaho.
                     nonbog 
                     (assoc nonbog-record
                            :Quantity unavail
                            :SRC src
                            :StartDay cannibal-start-t
                            :Duration (inc (- cannibal-end-t
                                              cannibal-start-t)))
                     idaho-quantity (- unavail diff)]]
                                        ;(cond
                                        ;(= diff 0) [(assoc idaho-record :Quantity unavail :SRC src)]

                                        ;(< diff 0) [(assoc idaho-record :Quantity (- unavail
                                        ;                                          diff) :SRC src)]
                                        ;:else [(assoc idaho-record :Quantity (- unavail
                                        ;                                   diff) :SRC src)
                                        ; (assoc nonbog-record :Quantity diff :SRC
                                        ;     src)]
           (if (or (= idaho-quantity (float 0))
                   (= idaho-quantity 0))
             ;;Don't need idaho, but even if the nonbog quantity is 0,
             ;;we keep it so that we could assign a quantity to it
             ;;later if we grow rc supply.
             [nonbog]
             ;;need idaho record, too
             [nonbog
              (assoc (idaho-record idaho-name)
                     :Quantity idaho-quantity
                     :SRC src
                     :StartDay idaho-start-t
                     :Duration (inc (- idaho-end-t idaho-start-t)))
              ]))
         (reduce concat))))

(def demand-records-root-order
  [:Type
   :Enabled
   :Priority
   :Quantity
   :DemandIndex
   :StartDay
   :Duration
   :Overlap
   :SRC
   :SourceFirst
   :DemandGroup
   :Vignette
   :Operation
   :Category] )

(def ^:dynamic *default-rc-ratio* 0.5)

;;Extant version of this "was" mildly assed up.  It acts like you
;;have the option to provide an RCAvailable column in the SupplyDemand
;;workbook, then craps out if it's not found since it drives into
;;a divide by 0 error (count of records is 0 etc.)
;;So we need to actually substitute the RC available default
;;as was originally intended.  I think we can flex this to allow
;;the presence of RCAvailable or not.  That's mildly lame now that
;;I think about it, but meh.  We'll allow data-driven column presence,
;;or the more useful default-rc-ratio.
(defn unavailables
  "Given the SupplyDemand worksheet, compute the precent of rc
  unavailable by src inside of a map.  Other values in the map are the
  averages of rc unavailable by five-digit src, by branch, and
  overall."
  [workbook-recs rc-supply]
  (let [available-rc (->> (workbook-recs "SupplyDemand")
                          (reduce (fn [acc {:keys [SRC
                                                   RCAvailable] } ]
                                    (if (number? RCAvailable)
                                      (assoc acc SRC RCAvailable)
                                      acc) ) {}))

         rc-unavail (->> (for [[src supply] rc-supply
                              ;;when we have a available number for the src
                              ;;otherwise, this will defer to
                              ;;idaho+cannibal-recs to find unavailable
                               :when (or (available-rc src)
                                         *default-rc-ratio*)]
                           ;;new assumption to default to 0.5 here

                           ;;src-available has to exist, has to be non-zero, and the supply has to be non-zero.
                           (let [avail (available-rc src  0)]
                             [src (- 1 (if (or (zero? avail)
                                               (zero? supply))
                                         *default-rc-ratio*
                                         (/ avail supply)
                                         ;;stopped.  should just rescan
                                         )) ]))
                        (into {} ) )
        unavail5 (into {} (map (fn [ [s unavail]] [ (subs s 0 5)
                                                   unavail]) rc-unavail))
        averages (branch-average rc-unavail)
        average (/ (reduce + (map second rc-unavail))
                          (count rc-unavail))]
    {:unavails rc-unavail
     :unavails-5 unavail5
     :unavails-branch averages
     :unavail-overall average}))

(defn get-idaho+cannibal-recs [workbook-recs rc-supply rc-unavailable {:keys [idaho-name] :as input-map}]
  (let [src-war-idaho (->> (workbook-recs "SupplyDemand")
                           (reduce (fn [acc {:keys [SRC] :as r}]
                                     (assoc acc SRC (get r (keyword idaho-name)))) {})) ]
    (idaho+cannibal-recs rc-supply
                         src-war-idaho
                         rc-unavailable input-map)))

;;we should have more safety here.
;;or allow title/untds optionally.
;;right now it's hard coded to UNTDS

(defn ensure-some-vignettes [xs]
  (if-not (seq xs)
    (throw (ex-info "We had a problem processing the vignettes file during out
                     input prep. This stems from taa.capacity/vignettes-to-file
                     and its expectation the the supply-demand workbook contains
                     the EXACT fields SRC and UNTDS in a worksheet named
                     SupplyDemand. Maybe you have TITLE or Title instead of
                     UNTDS? Maybe your SupplyDemand workbook doesn't have a
                     sheet named SupplyDemand?" {})) xs))


(defn get-vignettes
  "Return the vignette table records used for Demand Builder."
  [vignette-recs]
  (->> (columns->records vignette-recs
                         [:SRC :UNTDS] :Quantity :ForceCode)
       (map (fn [ {:keys [SRC] :as r} ]
              (assoc (clojure.set/rename-keys r {:UNTDS :Title})
                     :SRC2 (subs SRC 0 2)
                     :Strength 1
                     :Title10_32 10
                     :Non-Rot ""
                     :Comments "") ) )
       (remove (fn [r] (or (nil? (:Quantity r))
                           (zero?
                            (:Quantity r)))))))

(defn vignettes-to-file
  "Given the standard supply demand records with vignettes as columns,
  select only the columns for the vignettes we need, put them in a
  long table format, and then output the vignettes to an excel file
  for demand builder."
  [raw-vignette-recs vignette-names out-dir]
  (->> raw-vignette-recs
       (map (fn [r]
              (select-keys r (concat [:SRC :UNTDS]
                                     (map keyword vignette-names)))))
       (ensure-some-vignettes)
       (get-vignettes)
       (util/records->xlsx (io/file-path out-dir "vignettes.xlsx")
                           "Sheet1")))

;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;;
;;supply building tools
(def other-fields
  {:Type "Supply Record",
   :Enabled "TRUE",
   :Quantity 11,
   :Name "Auto",
   :Behavior "Auto",
   :CycleTime 0,
   :Policy "Auto",
   :Tags "Auto",
   :Spawntime 0,
   :Location "Auto",
   :position "Auto"})

(defn add-quantities
  "Given multiple forward stationed demands, add quantity of each
  forward stationed demand together."
  [supply-demand-rec forward-names]
  (->>
   forward-names
   (map keyword)
   (map supply-demand-rec)
   (filter number?)
   (reduce +)
   (int)))

(defn fwd-demands
  "Given a map of :compo to a set of demand names for that compo,
  return all of the demand names in a set.  Also works if a set is passed
  instead of a map for backward compatability."
  [compo-demands]
  (if (map? compo-demands)
    (reduce clojure.set/union (vals compo-demands))
    compo-demands))

(defn check-forwards
  "Check to see if we only have ac units forward like we used to for
  backwards compatability since now we're extending this to multiple
  compos."
  [forward-names]
  (if (set? forward-names)
    ;;only ac forward
    ;;maintains backwards compatability
    {:ac forward-names}
    forward-names))

(defn forward-reducer
  "Given one set of forward stationed demand names, conj the sum of
  those demand quanties onto the vector of quantities for each compo."
  [r compo-quantities name-set]
  (let [quantity (add-quantities r name-set)]
    (conj compo-quantities
          ;;conjs nil otherwise
          (when (not (zero? quantity))
            quantity))))

(defn forward-quantities
  "Returns a map of SRC to the forward stationed quantity."
  [record-map {:keys [forward-names]}]
  (let [{:keys [ac ng rc]} (check-forwards forward-names)]
    (->> (record-map "SupplyDemand")
         (reduce (fn [acc {:keys [SRC] :as r} ]
                   (assoc acc SRC
                          (reduce (partial forward-reducer r)
                                  [] [ac ng rc])))
                 {}))))

(defn tag-forward
  "Returns a key and value string for the SupplyRecord Tags field so
  that we can bin the forward stationed units."
  [forward-num]
  (str ":preprocess [align-units [["
       :forward " " forward-num "]]] "))

(defn tag-unavailable
  "Returns a key and value string for the SupplyRecord Tags field so
  that we can indicate the number of RC units that should be
  cannibalized."
  [percent]
  (str ":rc-unavailable " percent " "))

(defn bin? [bin-forward? compo compo-check quantity]
  (and bin-forward? (= compo compo-check) quantity))

(defn tag-supply
  "Return a tag for all supply records.  Currently only binning the forward
  stationed units."
  [bin-forward? compo src forward-nums unavailables merge-rc?]
  (let [[ac-forward ng-forward rc-forward] (forward-nums src)
        ;; _ (println [bin-forward? src compo
        ;;             (case compo "RA" ac-forward "ARNG" ng-forward rc-forward)])
        unavailable (get-unavailability src unavailables)]
    (str
     ;;start of tag
     "{"
     (when (bin? bin-forward? compo "RA" ac-forward)
       (tag-forward ac-forward))
     (when (bin? bin-forward? compo "USAR" rc-forward)
       (tag-forward rc-forward))
     (when (bin? bin-forward? compo "ARNG" ng-forward)
       (tag-forward ng-forward))
     ;;only going to use this tag for multiple reps for the RC so they
     ;;would have been merged into one compo.
     (when (and (= compo "USAR") merge-rc?)
       (tag-unavailable unavailable))
    ;;end of tag
    "}"
    )))


;;Need 0 quantities for a requirements
;;analysis record if we are binning forward
;;stationed supply.
;;For capacity analysis, 0 supply quantity
;;would be out of scope.
(defn replace-nils
  "Given a collection of fields and a collection of records, if the
  fields are nil, replace them with 0."
  [fields recs]
  (for [r recs]
    (reduce (fn [new-r field]
              (if (new-r field)
                new-r
                (assoc new-r field 0)))
            r fields)))

(defn prep-edta
  "Given a record from a SupplyDemand worksheet, prep the input data
  for the edta supply risk chart"
  [rc-unavailables upper upper-rc min-distance {:keys [RA USAR SRC] :as r} ]
  (let [[low-rc high-rc] (random/bound->bounds USAR [0 upper-rc]
                                               :min-distance min-distance)
        [low-ac high-ac] (random/bound->bounds RA [0 upper]
                                               :min-distance min-distance)]
    (-> r
     (assoc 
      :RC_Available (- 1 (get-unavailability SRC
                                             rc-unavailables))
      :RC high-rc
      :RA high-ac
      :T2 30
      :T3 60)
     (select-keys [:RC :RA :RC_Available :SRC :T2 :T3]) )))

;;TODO: revisit the edta-recs stuff here, we don't use it and it's a sideffect that can fail.
;;Just remove it. I don't think we provide anything to them.
(defn merge-rc [merge-rc? rc-unavailables {:keys [upper-rc
                                                  upper
                                                  min-distance]
                                           :or {min-distance 0
                                                upper-rc 1
                                                upper 1}
                                           :as input-map} recs]
  (if merge-rc?
    (let [modified-recs (map (fn [{:keys [ARNG USAR] :as r}]
                               (assoc r :USAR (+ ARNG USAR)))
                             recs)
          edta-recs (map (partial prep-edta rc-unavailables upper
                                  upper-rc min-distance)
                         modified-recs)
          _ (util/records->xlsx
             (util/edta-supply-path input-map)
             "Sheet1"
             edta-recs)]
      modified-recs)
    recs))

;;TODO: Spec out the supplydemand records, which fields must exist (right now [:SRC :UNTDS :RA :USAR])
;;TODO: when we merge, retain the merge info in tags?
;;we now allow the input-map to contain precomputed forward-nums, e.g. derived upstream,
;;but we support the legacy derivation if necessary.
(defn supply-table
  "Create the SupplyRecord for m4 from the SupplyDemand worksheet."
  [record-map rc-default-policy rc-unavailables
   {:keys [merge-rc? bin-forward? forward-nums] :as input-map}]
  (let [constant-cols [:SRC :UNTDS :RA :USAR]
        kept-cols (if merge-rc?
                    constant-cols
                    (conj constant-cols :ARNG))
        rs (->> (record-map "SupplyDemand")
                (replace-nils [:RA :USAR :ARNG])
                (merge-rc merge-rc? rc-unavailables input-map)
                (map (fn [r] (select-keys r kept-cols))))
        tblr (columns->records rs [:SRC :UNTDS] :Quantity :Component)
        policy-map (->> (record-map "policy_map")
                        (reduce (fn [acc {:keys [SRC CompositePolicyName]}]
                                  (assoc acc SRC
                                         CompositePolicyName)) {}))
        policy-map5 (into {} (map (fn [[s policy]]
                                    [( subs s 0 5) policy])
                                   policy-map))
        forward-nums (or forward-nums ;;map of {src [ac ng rc]}
                         (forward-quantities record-map input-map))
        final-recs (for [{:keys [Component SRC] :as r} tblr
                         :let [policy (if-let [p (policy-map
                                                  SRC)]
                                        p
                                        (if-let [p (policy-map5
                                                    (subs SRC 0 5))]
                                          p
                                          rc-default-policy))]]
                     (assoc
                      (clojure.set/rename-keys
                       (merge other-fields r) {:UNTDS :OITitle})
                      :Component (case Component
                                   "RA"   "AC"
                                   "ARNG" "NG"
                                   "USAR" "RC")
                      :Policy (if (= Component "RA") "Auto" policy)
                      :Tags  (tag-supply bin-forward? Component SRC
                                         forward-nums
                                         rc-unavailables
                                         (:merge-rc? input-map))))]
    (util/records->string-name-table final-recs)))

;; so the taa dir will have
;;a supply demand workbook for each demand
;;and forge output for each demand
;;maybe one timeline file?
(defn table->keyword-recs [table]
  (-> (tbl/keywordize-field-names table)
      (tbl/table-records)))

(defn in-uberjar?
  "Determines if we are running inside an uberjar or not.  This seems
  to work and returns true from MARATHON and the taa uberjar.  This
  will return false if loading a repl from a project using Nightcode
  or when cider jacking in to a project."
  []
  (= *file* "NO_SOURCE_PATH"))

(defn as-workbook
  "Loads an Excel workbook from resources if we are running tests, or loads the workbooks from filepath."
  [filepath]
  (if *testing?*
    (doc/load-workbook-from-resource filepath)
    (xl/as-workbook filepath)))

(defn load-workbook-recs
  "Given the path to an Excel workbook, each sheet as records and
  return a map of sheetname to records."
  [path]
  (->> (as-workbook path)
       (xl/wb->tables)
       (reduce-kv (fn [acc sheet-name table]
                    (assoc acc sheet-name (table->keyword-recs
                                           table)))
                  {})))

(defn copy-file [source-path dest-path]
  (java.io/copy (java.io/file source-path) (java.io/file dest-path)))

(defn copy-resource! [resource-filename new-dir]
  (let [resource-file (java.io/resource resource-filename)
        tmp-file (java.io/file new-dir resource-filename)]
    (with-open [in (java.io/input-stream resource-file)] (java.io/copy in tmp-file))))

(defn save-forge
  "Save the src by day worksheet as tab delimited text for demand
  builder.
  Expect SRC_By_Day to be a worksheet of the xlsx file located at forge-path."
  [forge-path out-path]
  (let [worksheet-rows (->> (as-workbook forge-path)
                            (ff/forge-wkbk->str))]
    (spit out-path worksheet-rows :append false)))

(defn replace-demand-and-supply
  "Load up a marathon workbook and replace the demand records and
  supply records."
  [m4-xlsx-path demand-path supp-demand-path out-path workbook-recs
   default-rc-policy set-demand-params periods-path parameters-path input-map]
  (let [initial-tables (-> (as-workbook m4-xlsx-path)
                           (xl/wb->tables))
        period-table ((-> (as-workbook periods-path)
                          (xl/wb->tables)) "PeriodRecords")
        parameter-table ((-> (as-workbook parameters-path)
                             (xl/wb->tables)) "Parameters")
        rc-supply (->> (workbook-recs "SupplyDemand")
                       (map (fn [{:keys [SRC ARNG USAR]}]
                              [SRC (int (reduce + (remove nil? [ARNG USAR])))]))
                       (into {}))
        rc-unavailables (unavailables workbook-recs rc-supply)
        demand-table (->> (tbl/tabdelimited->records demand-path)
                          (into [])
                          (concat (get-idaho+cannibal-recs
                                   workbook-recs rc-supply rc-unavailables
                                   input-map))
                          (map set-demand-params)
                          (util/records->string-name-table))
        supply-table (supply-table workbook-recs
                                   default-rc-policy
                                   rc-unavailables
                                   input-map
                                   )
        table-res (merge initial-tables {"DemandRecords" demand-table
                                         "SupplyRecords" supply-table
                                         "PeriodRecords" period-table
                                         "Parameters" parameter-table})
        ;;TODO
        ;;we can fix the generated tables here by ordering according to our schemas.
        ;;use marathon.schemas/known-schema and reordering table columns by schema field vector.
        ]
    (xl/tables->xlsx out-path table-res)
    ))

(def zero-results
  {:rep-seed 0
   :SRC 0
   :phase 0
   :AC-fill 0
   :NG-fill 0
   :RC-fill 0
   :AC-overlap 0
   :NG-overlap 0
   :RC-overlap 0
   :total-quantity 0
   :AC-deployable 0
   :NG-deployable 0
   :RC-deployable 0
   :AC-not-ready 0
   :NG-not-ready 0
   :RC-not-ready 0
   :AC-total 0
   :NG-total 0
   :RC-total 0
   :AC 0
   :NG 0
   :RC 0})

(defn no-demands
  "Given a marathon project, return a sequence of SRCs that have
  supply but no demand."
  [proj]
  (->> proj
       (a/load-context)
       (core/get-fillstore)
       ((fn [fillstore] (get fillstore :fillgraph)))
       (scope/derive-scope)
       (:out-of-scope)
       (filter (fn [[src reason]] (= "No Demand" reason)))
       (map first)))

(defn compo-quantities
  "Return a map of {src {'AC' quantity 'NG' quantity 'RC' quantity} from a marathon project."
  [proj]
  (->> proj
       (:tables)
       (:SupplyRecords)
       (tbl/table-records)
       (supply/quants-by-compo)))

(defn add-no-demand
  "Given a marathon project, generate results.txt records of all 0s
  for SRCs that don't have any demand.  These should appear at the top
  of the 1-n list."
  [proj reps phases lower upper]
  (let [quantity-map (compo-quantities proj)]
    (for [src (no-demands proj)
          rep (range reps)
          [p start end] phases
          :let [compo-map (quantity-map src)
                ac-quantity (compo-map "AC")
                [low high]   (random/bound->bounds
                              ac-quantity [lower upper])]
          n (if (= low high)
              [ac-quantity]
              (random/compute-spread-descending (inc high) low high))]
      (assoc zero-results
             :rep-seed rep
             :SRC src
             :phase p
             :AC n
             :NG (get compo-map "NG" 0)
             :RC (get compo-map "RC" 0)))))

(defn conj-in
  "for each value in a map, conj an item x, onto that value."
  [m x]
  (into {}
        (for [[k v] m]
          [k (conj v x)])))

;;A transducer to enable all records when used with xform-records.
(def enabling-fn
  (map (fn [{:keys [Enabled] :as r}]
         (assoc r :Enabled true))))

(defn enable-before-transform
  [trans-map]
  (conj-in trans-map enabling-fn))

(defn filter-srcs
  "Return a transducer that filters (or removes) records where the SRC
  doesn't match."
  [srcs filter?]
  (let [f (if filter? filter remove)]
    (f (fn [{:keys [SRC] :as r}]
         (contains? srcs SRC)))))

(defn supply-src-filter
  [srcs filter?]
  (enable-before-transform
   {:SupplyRecords
    ;;could have multiple transforms here, too.
    ;;They are evaluated from right to left.
    ;;Remove srcs with false
   [(filter-srcs srcs filter?)]
    }))

;;Then run rand-runs on this, saving as Excursion_results.txt
;;then could co-locate a usage.py
(defn spit-results [path results]
  (random/write-output path results)
  path)

(defn process-results [outpath input-map results-path]
  (let [results (tbl/slurp-records results-path)]
    (score/scores->xlsx results outpath input-map)))

(defn maybe-demand
  [include-no-demand proj reps phases lower upper xs]
  (if include-no-demand
    (concat xs (add-no-demand proj reps phases lower upper))
    xs))

;;updated with-runsite.
(defmacro with-runsite [site & body]
  "Conditionsl binding form.  If site evals to :cluster, then
   we require m4peer.core if it hasn't already been required,
   and bind the *run-site* dynvar to change the replication
   runs to be executed on the cluster.

   Note: was unable to do this with binding macro out of the box,
   since it assumes the m4peer.core/*run-site* macro exists already."
  `(cond (= ~site :cluster)
     (binding [m4peer.core/*run-site* :cluster]
       (m4peer.core/with-cluster-logging :random-out
         ~@body))
     (= ~site :debug) ;;run locally and log to std-out.
     (do (println [:debug-run :logging-to-out])
         ~@body)
     :else ;;otherwise (e.g. if nil)
     (do ;;init random-out logging.
         (println "Printing status to random-out.txt")
         (marathon.analysis.util/log-to "random-out.txt" ~@body))))

;;Note on serialization and true/false:
;;=====================================
;;due to the way hazelcast is serializing using java's Serializable interface,
;;we run into the case where it's creating new (Booolean. false) instances
;;on deserialization.  This screws up our checks, e.g. in (if (:Enabled r) ...)
;;since (Boolean. false) will be considered "truthy" by clojure, since it is
;;NOT identical to Boolean/FALSE (the static member).

;;Looked at some ways to work around this without changing anything downstream
;;that uses those semantics (primarily for filter). So one easy way to change a
;;project so that downstream works is to lift booleans into nil | not-nil. so
;;even nil | :true works. or nil | :enabled. For now, when we hit the
;;serialization barrier, we project them thusly. The MORE ideal way to do this
;;would be to have Serializable deserialize boolean values to Boolean/FALSE.

;;After messing with the one, we ultimately go with a better serialization option.
;;hazeldemo.utils introduces a serialization wrapper around function args, which
;;packs them into a byte array (via Nippy), which is then wrapped as a clojure
;;hash-map {:contents ...} when it gets presented to hazelcast.  A corresponding
;;unpack function can deserialize the input into clojure (via nippy), which
;;correctly handles true/false values, and then we pack the result of the function
;;call to send back (and ultimately unpack on the reciever).

;;https://stackoverflow.com/questions/18676956/boolean-false-in-clojure

;;modify our input-map to recognize run-site.
;;if run-site exists, we either have :local | :cluster.
;;if it's :cluster, we'll try to execute on the cluster by
;;requiring-resolve m4peer.core, binding its run-site, and
;;then doing the runs.
(defn do-taa-runs
  [in-path {:keys [identifier resources-root phases compo-lengths reps lower
                   lower-rc upper upper-rc threads include-no-demand seed
                   transform-proj min-distance conj-proj run-site]
            :or {seed random/+default-seed+ lower-rc 1 upper-rc 1
                 min-distance 0} :as input-map}]
  (let [proj (a/load-project in-path)
        proj (merge proj conj-proj)
        proj (-> (if transform-proj
                   (a/update-proj-tables transform-proj proj)
                   proj)
                  ;;we require rc cannibalization modification for taa
                  ;;but maybe this isn't standard for ac-rc random
                  ;;runs yet
                  (random/add-transform random/adjust-cannibals []))
        ;;proj (ensure-truthy-bools proj) ;;clustering fix.
        out-name (io/file-path resources-root (str "results_" identifier))
        results-path (str out-name ".txt")
        risk-path    (str out-name "_risk.xlsx")]
    (binding [random/*threads* threads]
      (with-runsite run-site
        (->> (random/rand-runs-ac-rc min-distance lower-rc upper-rc
                                     proj :reps reps :phases phases
                                     :lower lower
                                     :upper upper :compo-lengths
                                     compo-lengths
                                     :seed seed)
             (maybe-demand include-no-demand proj reps phases lower upper)
             (spit-results results-path)
             (process-results risk-path input-map))))))


;;Static Run Planning
;;===================
;;The following are derived from do-taa-runs and serve as a means
;;to generate offline, static run-plans for work estimation or
;;batch processing e.g., on non-interactive PBS in an HPC system.

;;taa-dry-run provides a specification for the actual work items that
;;will be generated to feed a supply variation analysis. We don't run
;;any simulation here, so it's very fast to just generate the potential
;;runs.  This serves as a specification for run plans, where the designs
;;can be distributed across nodes however.
(defn taa-dry-run
  [in-path {:keys [identifier resources-root phases compo-lengths reps lower
                   lower-rc upper upper-rc threads include-no-demand seed
                   transform-proj min-distance conj-proj run-site]
            :or {seed random/+default-seed+ lower-rc 1 upper-rc 1
                 min-distance 0} :as input-map}]
  (let [proj (a/load-project in-path)
        proj (merge proj conj-proj)
        original-replicator (proj :replicator)
        variable-reps? (clojure.string/includes? (str original-replicator)
                          "taa.core$project__GT_variable_reps")
        proj (-> (if transform-proj
                   (a/update-proj-tables transform-proj proj)
                   proj)
                  ;;we require rc cannibalization modification for taa
                  ;;but maybe this isn't standard for ac-rc random
                  ;;runs yet
                  (random/add-transform random/adjust-cannibals [])
                  ;;we basically turn off replication.
                  (assoc :original-replicator original-replicator
                         :replicator (fn [proj] 1)))]
    (binding [random/*exec-experiments* (fn [p]  [p])]
      (->> (random/rand-runs-ac-rc min-distance lower-rc upper-rc
                                   proj :reps reps :phases phases
                                   :lower lower
                                   :upper upper :compo-lengths
                                   compo-lengths
                                   :seed seed)
           (map (fn [{:keys [src tables reps original-replicator] :as prj}]
                  (let [supply (->> tables
                                    :SupplyRecords
                                    marathon.analysis.experiment/grouped-supply
                                    (reduce-kv (fn [acc compo rec]
                                                 (assoc acc compo (:Quantity rec)))
                                               {}))
                        effective-reps (cond original-replicator
                                            (original-replicator prj)
                                            :else reps)]
                    {:root-project in-path
                     :src src
                     :supply supply
                     :reps effective-reps
                     :volume (* effective-reps (->> supply vals (reduce +)))})))))))


;;Batch Runs
;;==========

;;This infrastucture exists to plumb in api support for executing
;;a run-plan.  This serves as a replacement for do-taa-runs, where
;;batch-taa-runs accepts new args for an in-path and a batch.
;;We assume the caller has already read/loaded a batch, and has
;;the path to a common M4 project shared across batches, and
;;that the original input-map used to generate the run-plan is
;;also being supplied.

;;batch is a vector of
;;{:src "55633K100", :supply {"AC" 0, "RC" 27}, :reps 2, :volume 54}
;;since the original project is split by SRC, we'll
;;group the batches by SRC and use that to filter out SRCs that don't
;;matter to us.
;;We're just updating supply records based on the supply mix,
;;and injecting our rep-scheme into the :reps key for
;;the resulting project (and removing any replicator key)
;;to get the prescribed number of reps in.
(defn expand-batch [{:keys [src tables] :as proj} src->designs]
  (when-let [designs (src->designs src)]
    ;;generate a project for each one.
    (for [{:keys [supply reps]} designs]
      (let [old-supply (->> tables :SupplyRecords)
            new-supply (->> old-supply
                            tbl/table-records
                            (map (fn [{:keys [Component] :as r}]
                                   (assoc r :Quantity (get supply Component 0))))
                            tbl/records->table)]
        (-> proj
            (dissoc :replicator)
            (assoc :reps reps)
            (assoc-in [:tables :SupplyRecords] new-supply))))))


(defn batch-runs [proj batch & {:as optional-args}]
  (let [src->designs
        (->> (group-by :src batch)
             (reduce-kv (fn [acc src xs]
                          (assoc acc src
                                 (vec (sort-by (fn [{:keys [volume reps]}]
                                                 (double (- (/ volume reps)))) xs)))) {}))
        _ (println src->designs)]
  (binding [random/*project->experiments*
            (fn [proj & rest]
              (expand-batch proj src->designs))]
    (apply random/rand-runs proj
           (mapcat identity optional-args)))))

;;we assume the caller provides the input map as part of the run script.
;;note: we can't serialize input-maps 100% because Craig had legacy stuff
;;in there with inline anonymous functions, which don't serialize across
;;nodes.  They need to be loaded from source (not a problem here).
;;for pragmatism, we copy/paste most of the params from the input-map
;;here from do-taa-runs, although we'll basically be ignoring them in effect
;;by following the run-plan defined in the batch.
(defn batch-taa-runs
  [in-path batch {:keys [identifier resources-root phases compo-lengths reps lower
                         lower-rc upper upper-rc threads include-no-demand seed
                         transform-proj min-distance conj-proj run-site]
                  :or {seed random/+default-seed+ lower-rc 1 upper-rc 1
                       min-distance 0} :as input-map}]
  (let [proj (a/load-project in-path)
        proj (merge proj conj-proj)
        proj (-> (if transform-proj
               (a/update-proj-tables transform-proj proj)
               proj)
                  ;;we require rc cannibalization modification for taa
                  ;;but maybe this isn't standard for ac-rc random
                  ;;runs yet
                  (random/add-transform random/adjust-cannibals []))
        ;;proj (ensure-truthy-bools proj) ;;clustering fix.
        out-name     (io/file-path resources-root (str "results_" identifier))
        results-path (str out-name ".txt")
        risk-path    (str out-name "_risk.xlsx")]
    (binding [random/*threads* threads]
      (with-runsite run-site
        (->> (batch-runs proj batch
                         :reps   reps
                         :phases phases
                         :lower  lower
                         :upper  upper
                         :compo-lengths compo-lengths
                         :seed seed)
             (maybe-demand include-no-demand proj reps phases lower upper)
             (spit-results results-path)
             (process-results risk-path input-map))))))

;;Input Builds
;;============

;;Best way to structure taa inputs?
;;might use the same timeline, so keep the path specified to that and
;;the supply demand (so that we don't have to rename supplydemand)
;;so don't loop over each excursion.

;;look like all literal values, so make one function call (do-taa) in usage
;;with a map, then I simply need to load-file usage (keep this call
;;commented in usage and keep an accompanying clj file to call it

;;TODO: path to eliminate SE- prefix requirement in timeline/agenda
;;references:
;;TODO: Deprecate after we move to agendas.

;;Right now, TAA emits the forge file associated with the forgepath, into
;;a file named FORGE_SE-forgename, where forgename is from the input-map
;;entry for :forge-files, {forgename forgepath}
;;So given {"2" "path/to/2.xlsx"}, we get a file emitted as "FORGE_SE-2.txt"
;;and when we compose the timeline, it resolves SE-2 in the timeline to FORGE_SE-2.txt somehow.
(defn prep-builder-files
  "Setup directories and input files for demand builder."
  [builder-inputs-path
   workbook-recs
   outputs-path
   {:keys [resources-root
           supp-demand-path
           vignettes
           default-rc-policy
           identifier
           timeline-name
           forge-files] :as input-map}]
  ;;setup
  (io/make-folders! (io/file-path  builder-inputs-path "Outputs"))
  (vignettes-to-file (workbook-recs "SupplyDemand") vignettes
                              builder-inputs-path)
  ;;move the timeline to this directory (copy)
  (if *testing?*
    (copy-resource! timeline-name builder-inputs-path)
    (copy-file (io/file-path resources-root timeline-name)
               (io/file-path builder-inputs-path "timeline.xlsx")))
  (doseq [[forge-name forge-file-name] forge-files
          :let [in-path (if *testing?*
                          forge-file-name
                          (io/file-path resources-root forge-file-name))]]
          (save-forge in-path (io/file-path outputs-path ;;TODO: Can we elide the SE- requirement? This is forced.
                                            (str "FORGE_SE-" forge-name ".txt")))))

(defn order-proj [m]
  (let [order-fields (fn [k t]
                       (if-let [schem (marathon.schemas/get-schema k)]
                         (align-fields-by (vec (keys schem)) t)
                   t))]
    (->> m
         (reduce-kv (fn [acc k t]
                      (assoc acc k (order-fields k t)))
                    {}))))
(def proj-order [:PolicyRecords :CompositePolicyRecords :PeriodRecords
                 :Parameters :DemandRecords :SupplyRecords :SRCTagRecords
                 :GhostProportionsAggregate :RelationRecords])
(def proj-str-order (mapv name proj-order))

(defn order-keys-by [v m]
  (let [ks     (keys m)
        sorted (general/align-by ks v)]
    (apply array-map (interleave sorted (map m sorted)))))

;;TODO: get table order in worksheet output sorted.
(defn process-proj [table-xform proj-tables]
  (let [in (->> proj-tables
                (keyword-keys) ;;make it familiar for table-xforms convention.
                (reduce-kv (fn [acc k t]
                             (assoc acc k (tbl/keywordize-field-names t))) {}))]
    (->> (if (and table-xform (not= table-xform identity))
                           (table-xform in)
                           in)
         order-proj
         (reduce-kv (fn [acc k t]
                      (assoc acc k (tbl/stringify-field-names t))) {})
         (order-keys-by proj-order))))

;;we just scrape the demand records, pulling out items with
;;Category "Forward", and lifting :compo from their Tags.
;;note: we aren't adding totals.  if we have duplicate records,
;;we'll only have the last value.  this is normal for our forward deployed/fenced
;;cases, but one can imagine corner cases or unintended setups in the agenda that
;;could befall a user.
(defn derive-forward-supply [demand-table]
  (->> demand-table
       tbl/keywordize-field-names
       tbl/table-records
       (filter (fn [{:keys [Category]}]
                 (= Category "Forward")))
       (reduce (fn [acc {:keys [SRC Quantity Tags]}]
                 (let [{:keys [compo] :or {compo :ac}} (clojure.edn/read-string Tags)]
                   (update acc SRC (fn [entry]
                                     (assoc (or entry {:ac nil :ng nil :rc nil})
                                            compo (long Quantity))))))
               {})
       (reduce-kv (fn [acc k {:keys [ac ng rc]}]
                    (assoc acc k [ac ng rc])) {})))

;;v2
;;in updated pipeline, we build tables from inputs.
;;we excise much of the "magic options" that showed up
;;from accreted growth, and instead codify them as agenda processing
;;rules upstream via taa.agenda.
(defn replace-demand-and-supply-agenda
  "Load up a marathon workbook and replace the demand records and
  supply records."
  [m4-xlsx-path supp-demand-path out-path workbook-recs
   default-rc-policy periods-path parameters-path
   {:agenda/keys [items] :as input-map}]
  (let [initial-tables (-> (as-workbook m4-xlsx-path)
                           (xl/wb->tables))
        period-table ((-> (as-workbook periods-path)
                          (xl/wb->tables)) "PeriodRecords")
        parameter-table ((-> (as-workbook parameters-path)
                             (xl/wb->tables)) "Parameters")
        rc-supply (->> (workbook-recs "SupplyDemand")
                       (map (fn [{:keys [SRC ARNG USAR]}]
                              [SRC (int (reduce + (remove nil? [ARNG USAR])))]))
                       (into {}))
        ;;TODO: Connect the supply side RCUnavailable computation to the demand side, .e.g.,
        ;;custom column naming etc. would be really nice.
        rc-unavailables (unavailables workbook-recs rc-supply)

        demand-table (->> (agenda/agenda->demands input-map items)
                          util/records->string-name-table)
        forward-nums (derive-forward-supply demand-table) ;;(forward-quantities record-map input-map)
        supply-table (supply-table workbook-recs
                                   default-rc-policy
                                   rc-unavailables
                                   (assoc input-map :forward-nums forward-nums))
        proj-tables  (merge initial-tables {"DemandRecords" demand-table
                                            "SupplyRecords" supply-table
                                            "PeriodRecords" period-table
                                            "Parameters"    parameter-table})
        table-xform  (input-map :table-xform/pre identity)
        table-res    (process-proj table-xform proj-tables)]
    (xl/tables->xlsx out-path table-res)))

(defn preprocess-taa-legacy
  "Does all of the input preprocessing for taa. Returns the path to
  the m4 workbook that was generated as a result."
  [{:keys [resources-root
           supp-demand-name
           policy-map-name
           vignettes
           default-rc-policy
           set-demand-params
           identifier
           base-m4-name
           phases
           compo-lengths
           reps
           lower
           upper
           threads
           periods-name
           parameters-name] :as input-map}]
  (let [in-root (if *testing?* "" resources-root)
        supp-demand-path (io/file-path in-root supp-demand-name)
        policy-map-path (io/file-path in-root policy-map-name)
        input-map (assoc input-map :supp-demand-path supp-demand-path)
        base-m4-path (io/file-path in-root base-m4-name)
        workbook-recs {"SupplyDemand" ((load-workbook-recs
                                        supp-demand-path) "SupplyDemand")
                       "policy_map" (first (vals (load-workbook-recs
                                                  policy-map-path)))}
        builder-inputs-path (io/file-path resources-root (str identifier "_inputs"))
        outputs-path (io/file-path builder-inputs-path "Outputs")
        ;;and place in
        ;;the Excursion_m4_workbook.xlsx
        out-path (io/file-path resources-root (str "m4_book_" identifier ".xlsx"))]
    ;;setup files for demand builder
    (prep-builder-files builder-inputs-path workbook-recs
                        outputs-path input-map)
    ;;run demand builder
    (plugin/root->demand-file builder-inputs-path)
    ;;create a new m4 workbook, replacing the demand and supply worksheets
    (replace-demand-and-supply base-m4-path (io/file-path outputs-path
                                                 "Outputs_DEMAND.txt")
                               supp-demand-path out-path workbook-recs
                               default-rc-policy
                               set-demand-params
                               (io/file-path in-root periods-name)
                               (io/file-path in-root parameters-name)
                               input-map)
    out-path))
;;TODO: detect inputmap v2 and dispatch on new codepath in the presence of agenda entries.
;;if we detect and agenda/items entry, we don't do the deman builder stuff.
;;we use a different
(defn preprocess-taa
  "Does all of the input preprocessing for taa. Returns the path to
  the m4 workbook that was generated as a result."
  [{:keys [resources-root
           supp-demand-name
           policy-map-name
           vignettes
           default-rc-policy
           set-demand-params
           identifier
           base-m4-name
           phases
           compo-lengths
           reps
           lower
           upper
           threads
           periods-name
           parameters-name]
    :agenda/keys [items] :as input-map}]
  (if-not items
    (preprocess-taa-legacy input-map) ;;backwards compat.
    (let [in-root (if *testing?* "" resources-root)
          supp-demand-path (io/file-path in-root supp-demand-name)
          policy-map-path (io/file-path in-root policy-map-name)
          input-map (assoc input-map :supp-demand-path supp-demand-path)
          base-m4-path (io/file-path in-root base-m4-name)
          workbook-recs {"SupplyDemand" ((load-workbook-recs
                                                supp-demand-path) "SupplyDemand")
                         "policy_map" (first (vals (load-workbook-recs
                                                    policy-map-path)))}
          ;;the Excursion_m4_workbook.xlsx
          out-path (io/file-path resources-root (str "m4_book_" identifier ".xlsx"))]
      ;;create a new m4 workbook, replacing the demand and supply worksheets,
      ;;using the agenda.
      (replace-demand-and-supply-agenda base-m4-path supp-demand-path out-path
        workbook-recs default-rc-policy (io/file-path in-root periods-name)
        (io/file-path in-root parameters-name) input-map)
      out-path)))

(defn do-taa
  "Highest level entry point to do a TAA run given a map of input
  values.  This does both the preprocessing and MARATHON runs."
  [{:keys [testing?] :as input-map}]
  (binding [*testing?* testing?]
    (let [out-path (preprocess-taa input-map)]
    (do-taa-runs out-path input-map))))


;;supply: search for parent, child relationship
;;make a set of SRCs. filter that set such that if the parent
;;exists, so does the child.
#_#_
{:ParentSRC " 01300K000", :ChildSRC "01205K000"}

{:ParentSRC "01300K000", :ChildSRC "01205K000"}

;; (def pc-recs (tbl/copy-records!))
;; (def supply-recs (tbl/copy-records!))

(defn parent-and-child
  "returns those supply SRCs for which a child exists in the supply also."
  [pc-recs supply-recs]
  (let [p-to-cs (->> (map (juxt :ParentSRC :ChildSRC) pc-recs)
                     (reduce (fn [acc [p c]] (if (contains? acc p)
                                               (assoc acc p (conj (acc p) c))
                                               (assoc acc p #{c}))) {}))
        enabled-supply (->> supply-recs
                            (filter (fn [r] (= "TRUE"
                                               (clojure.string/upper-case (:Enabled r)) )))
                            (map (fn [r] (:SRC r)))
                            (into #{}))]
    (for [s enabled-supply] [s (clojure.set/intersection (p-to-cs
                                                          s) enabled-supply)])))

(defn find-children2
  "given a map where the keys are parents and the values are sets
  of children, find all children for each parent."
  [m]
  (for [ [k v] m]
    [k
     ;;v should be a set
     (loop [remaining-children v
            found-children #{}]
       (if (empty? remaining-children)
         found-children
         (recur (reduce clojure.set/union (for [c remaining-children] (if-let [res (m c)]
                                                                        res #{})))
                (clojure.set/union found-children remaining-children))))]))
