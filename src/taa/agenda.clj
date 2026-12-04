;;NS that builds out functionality for a much more expressive
;;agenda for TAA demand.  This replaces the legacy hodgepodge of
;;input-map keys, demand-paramter functions, and spaghetti with
;;a unified representation of :agenda/items and :agenda/sources,
;;along with an extensible multimethod that can adapt to new types
;;of data sources that yield demand records.

;;It occurs to me that this is a substantial piece of a much larger
;;topic w.r.t. building M4 (typically TAA style) workbooks in general.
;;There is probably a nicer place to collate our stuff, like project
;;synthesis or something, wherein we have established automation paths
;;for building MARATHON project/workbook inputs.
(ns taa.agenda
  (:require [spork.util [io :as io] [table :as tbl]]
            [spork.util.excel.core :as xl]
            [marathon.analysis.util :as a]
            [demand_builder.forgeformatter :as ff]))

;;TODO:
;;With the cases of Forward demands, HD, and Cannibalization, we have these
;;demands that are inferred from columns in the supply/demand file, which
;;are effectively "special" columns.  Can we sort of unify this stuff so
;;that we can define the columns arbitrarily?  Effectively:
;;this is the column, here are is its processing?

;;When we define the vignettes that's kind of what we do...
;;So another way to look at this is...
;;As a function of the Vignette, we want to do some transformation.

;;We also have the timeline stuff where we are placing things in.
;;Can we just elide the timeline and specify that programatically?
;;So we can dispatch if it's a known vignette type?

;;FORGE demands -> translate all demands (offset StartDay with the start time from the timeline)
;;                 separate PHIV into separate DemandGroup (this is a craig thing)

;;HD Demands -> set the demand category and source first criteria and a default priority,
;;              as per taa.capacity/idaho-record

;;Cannibalization -> Depends on rc availability and current supply.
;;                   RC availability is assumed immutable.
;;                   We assume that if an exogenous process varies supply, it will also vary this demand
;;                   quantity for us [e.g. don't worry about it in computing demand records]
;;                       This happens in an exogenous process in marathon.analysis.random, when taa.capacity
;;                       invokes the supply variation pipeline to compute performance data (do-too-runs)
;;                       There is a nice separation of concerns between building the initial worbook
;;                       that packs all the necessary information to inform supply variation, with a starting
;;                       supply and demand, and a generative process that can leverage that information
;;                       to maintain the necessary invariants:
;;                            --cannibalization demand quantity is a function of the current RC supply,
;;                              relative to the rc-unavailable indicated in the RC supply record tags.
;;                            --if you change supply, you must recompute the demand quantity.

;;Rotational (aka default) -> Translate according to start and according to duration.
;;                            Default [SF CAT] are [Uniform Rotational]

;;proposal for alternate format that lets us drop the legacy cruft from the timeline,
;;and compose our demands in one place.  We have a vector of demand instances that
;;identify
;;TODO: build spec for this
#_
{:id  "a reference to a column or keyed FORGE file that we can draw on for demand records."
 :type "a rule that indicates how to process this agenda item. e.g. :FORGE :HD: rotational" or a function reference.
 & {:keys [Priority StartDay Duration SourceFirst] :as opts} ;;common fields from DemandRecords or arbitrary metadata.
 ;;Any keys that are not canonical DemandRecord fields will be merged into Tags and eventually into the Demand entity's
 ;;components.  This allows flexibility in injecting user defined data as needed, e.g. for demand rule processing
 ;;or other behaviors.
 ;;We may allow StartDay to be a string that coincides with a resolvable Phase name.
 }

;;Example agenda.
;;An agenda allows us to combine timing, demand record generation rules,
;;and demand record field overrides.
;;The effect is that we have a centralized place to define this stuff that can be
;;managed.
;;We can allow timing information to be resolved relative to phase information.
;;This lets us plug in timings relative to a specific phase, then drive everything
;;by phase [we should do the same thing with period records....]
;;An agenda item gives us a way to generate demand records.
;;So we have a multimethod that can dispatch on :type, or alternately
;;we just have functions that obey the spec and get registered somewhere.
;;By default, we merge the opts map into our input-map and provide that
;;when we emit demand records.

;;So our process to emit demands is now localized per agenda item.
;;Each item dictates how to generate demand records based on its type
;;,options, source data, and rules.  Each set of records is then
;;concatenated to form the DemandRecords for the resulting workbook.

;;This allows us to inject literal DemandRecords pretty easily too.


;;maybe we define our source of demands, then have the agenda
;;scheduling them?

;;source of demands -> maps demand id to a source of 1 or more demand
;;records.

;;implicitly, keys become the demands.

;;nothing stops us from having 2 different forms here.
;;I think the default vector-of-maps works fine.
;;We can define operations to apply a timeline to that (need names though).
;;alternately, we can have operations defined in the entries to allow
;;translation and stuff.
;;kind of like working with svg and the like.

;;pull this shit in and process it.

;;default -> apply data fields literally as merges to the demand record
;;forge-> apply StartDay as an offset, merge other fields, configure with opts.
;;  magic?  magic is okay if we understand the semantics and it makes things easier
;;  to express.

;;Any valid source of items for the agenda could come in, e.g. literal
;;demand records, a function that evaluates to demand records, rules
;;the we can parse to figure out an agenda etc.
;;So we can have some substantial flexiblility here to define various
;;schedules for different cases.

;;if we use workbook path specs we can get a nomenclature of wbpath.xlsx/sheet/column
;;etc.
;;The default schema sort of implies we have the supplydemand setup etc.

;;we can have an implicit option for :offset where it's true, so by DEFAULT, we
;;offset the StartDay by the amount described by StartDay, otherwise if the value is not truthy,
;;we replace the value literally.
;;Conversely, we can specify a generic "literal" value in opts.....

;;what about tags?
;;  anything that's not a canonical field gets merged into tags.
;;note, we can defn transforms declaratively using epsilon.


;;if no source prescribed, try to match id to known sources by type.
;;we can have a bound source provider during processing that takes the input map,
;;allows a global definition and goes from there.  otherwise we scrape the sources
;;from the agenda items and overlay/merge them into the source provider.
;;TODO: generate a QA report for the stuff we used, stuff we ignored, allow
;;easy rendering of agenda for quick visual.

;;should allow placing rules as well, like "phase3" etc.
;;have to resolve fields to values, based on context.

;;TODO: sanity check: id's sources must all resolve, throw error on unresolved id or
;;invalid source.
;;From now on, if it exists in agenda, id must resolve or is error.
;;This will help with QA

;;source is optional.  we'll populate with defaults from input-map
;;:sources {:default supply-demand "SE-2" path-to-21}


;;rc-unavailable needs to have percentages computed.
;;we can do this separately in the rc-unavailable rule, as long as the input
;;has RCAvailable, USAR and ARNG fields.  otherwise we use default.
;;This is a demand that is a function of supply, but since we're passing the source in,
;;we're all good.

;;use multimethod to process demand rule by type.
;;we'll evaluate rules in the context of an inputmap
;;inputmap will supply the default (global) supply-demand and forge demand files.
;;so we'll have {:keys [id type source]}

;;when we parse an agenda, we want to gather the data sources, read them, and cache
;;the in-memory representations.  then use that for resolving sources as we go.

;;then for each rule, we resolve the rule against the sources in context.
;;create records according to the rule.

;;we expect supplydemand files to have src ac arng usar rcunavailable demand-col+
;;  common semantics: any kvps aside from id/type/opts are parsed:
;;    keys that map to canonical DemandKeys are merged into the resulting record
;;    other keys are merged into :tags map of the resulting record and prn'd.

;;  For :rotational demands, we just lift the [src demand-col] field where demand-col = id
;;  For :forge demands, we run the forge demand processor to get records of forge demands
;;       from the input workbook src-by-day sheet.
;;       we have the option to separate phiv, which makes the phiv emitted demand records their own
;;       demand group, separate from the rest of the conflict.
;;  For :fenced demands, we lift the [src demand-col] and process it as a fenced demand record
;;  For :hd demands, we lift the [src demand-col] and process it as an HD demand record.
;;  For :rc-unavailable, we already have the pipeline computing the supply side for us.
;;    We'll either duplicate that (from taa.capacity/replace-demand-and-supply) when computing
;;    the agenda-specified demand or otherwise.  It makes sense to just stick with the existing
;;    stuff since it taps into the *rc-availability* assumption dynvar for now and stuff just
;;    works.
;;  For :literal just directly inject a sequence of demand records.
;;       alternately, we can just infer that non-map seqs are sequences of literal
;;       demand records.

;; Agenda really just computes demand records.  Our primary objective is to replace the
;; legacy spread of different stuff with a simplified place we can define and extend
;; new types of demand. We can also build out transformations on agendas to make it
;; easy to derive new agendas from old ones.

;;this is the stuff taa.
;; rc-supply (->> (workbook-recs "SupplyDemand")
;;                (map (fn [{:keys [SRC ARNG USAR]}]
;;                       [SRC (int (reduce + (remove nil? [ARNG USAR])))]))
;;                (into {}))
;; rc-unavailables (unavailables workbook-recs rc-supply)

;;since we're only concerned with demand records

;;by default we provide template/merging behavior with
;;semantics specified by the :type of the adapter.
;;In this case, the template has whatever limited information
;;is provided by the adapter's item->records implementation.

;;We will retain several catch-all processing hooks to help allow
;;generic processing of records prior to emission into workbook
;;form, via table-xforms or something similar.

;;For now, the templating assumes we have only literal
;;information.

;;keys we recognize as demand record stuff.
(def dkeys
  #{:Enabled	:Priority :Quantity	:StartDay :Duration :Overlap
    :SRC	:SourceFirst :DemandGroup	:Vignette :Operation :Category
    :Tags})

(def item-keys #{:id :type :opts})

(defn tags->map [l]
  (cond (map? l) l
        (or (= l "Auto") (= l "") (nil? l)) {}
        (string? l) (clojure.edn/read-string l)
        :else (throw (ex-info "cannot parse Tags entry" {:in l}))))

(defn map->tags [m] (with-out-str (pr m)))
(defn merge-tags [l r]
  (let [l (tags->map l)
        r (tags->map r)]
    (map->tags (merge l r))))

;;we just want to merge canonical fields in demand records and the
;;template item.
(defn ->merge-template [item]
  (let [{:keys [merges tags]}
          (->> item
               keys
               (group-by (fn [k] (cond (dkeys k) :merges
                                       (item-keys k) :ignore
                                       :else :tags
                                       ))))
        new-tags     (select-keys item tags)
        merge-fields (select-keys item merges)]
    (fn merger [drec]
      (-> drec
          (assoc :Tags (merge-tags (drec :Tags) new-tags))
          (into merge-fields)))))

;;TODO: might be usueful to have sheet-paths as valid
;;file path definitions.
;; e.g., if we enter into an xlsx file, like
;;/usage/m4_book_AP.xlsx/Alpha, we could lift that sheet out directly.
;;right now we have (legacy) hard coded paths in the taa spec.
;;e.g., SupplyDemand must exist in the workbook.

;;assume separate workbooks for now.

;;we'll memoize the templates for now based on
;;structural equality.  more of a convenience than
;;a massive perf opt, but still keeps from recomputing.

;;default workflow is to apply the item's rules to produce
;;one or more demand records, then map the merge template fn over them.
(defmulti agenda-item->demands (fn [input-map {:keys [type] :as item}] type))

;;I think we'll relax this a bit.
;;legacy:

;;:supp-demand-name (craig prescribed a text path to the supplydemand
;;file, we'll allow in-memory as well, or just cache it and flush the cache
;;when we start processing a batch).

;;:forge-files {"A" "FORGE_A.xlsx"}

;;since we're playing with a global mapping of source files
;;to agenda items keyed by :id, we can implement a simple resolver
;;for data-sources.  Then when we process the agenda item's data we
;;can override any :source input and use that if provided,
;;otherwise we fall back to the data-sources from the input-map.

;;so for forge-21 and our normal supply-demand worksheet path, we
;;can have data sources specified by :id.  when we go to resolve
;;an agenda item, if we don't have an {:opts {:data-source ....}}
;;then we'll fall back to the input-map :data-sources, trying to
;;find the :id entry in the default data-sources.

;;{:agenda/sources
;;  {:default supply-demand
;;   "SE-21" "FORGE_A.xlsx"}}

;;we'll also allow data sources to be polymorphic, accepting
;;anything that can coerce to a table (by default, 1 table).
;;so paths 

;;so the current discriminator for input-map v2 is, if we have
;;:data-sources and an :agenda entry, we will build demand from
;;them.  otherwise we fallback to the legacy path in taa.capacity
;;and prior input-maps will continue to work as before.

;;we'll also replace set-demand-params and the like with a generic
;;table-xforms map, where we can apply any final transformation to
;;the tables prior to saving.

;;so our input-map defines :agenda/sources with {:default ...}
;;and :agenda/items with the actual vector of agenda items to parse.
;;when we parse an agenda item, we map across the input-map and the agenda.
;;we'll load data sources and cache them as necessary, then flush the cache when
;;we're done.

;;get a source supply-demand and parse all the rotational agenda items into
;;demand records.

#_
(vignettes-to-file (workbook-recs "SupplyDemand") vignettes
                   builder-inputs-path)

;;we can resolve filepaths that point to xlsx files with an extra child
;;as a worksheet.  Makes it easier to call our shots.
;;basically db adapter / table provider API that can extend to xlsx files.
;;would allow us to use multiple sheets in a workbook.  big expressive win.
;;or connect to a db etc.  think about it.

;;man we've written this several times lol, ah well.
;;it suits our custom purpose for just grabbing xlsx stuff.
;;maybe we can encode sheetpaths to make it extra cool.
;;default (no sheet path) grab the first worksheet.
;;otherwise grab a named sheet in the path (TODO)
;;can we encode sheetpaths?

;;maybe this can live in taapost and just get reused.  dunno.
(defn as-table [in]
  (cond (extends? spork.util.table/ITabular (type in))
        in
        (coll? in)
        (-> in tbl/keywordize-field-names tbl/records->table)
        (string? in)
        (if (clojure.string/includes? in ".xlsx")
          (->> (xl/xlsx->tables in) vals first tbl/keywordize-field-names) ;;lame
          (->> (tbl/lines->table in) tbl/keywordize-field-names))
        :else (throw (ex-info "unknown table table" {:in in}))))

;;find the path to source and coerce to table.
(defn resolve-source [root src]
  (cond (string? src)
        (if (clojure.string/starts-with? src io/+separator+)
          src
          (let [src  (clojure.string/replace src root "")
                path (io/file-path root src)]
            path))
        (coll? src) src))

(defn closest-source [{:keys [resources-root] :agenda/keys [sources] :as input-map}
                      {:keys [id type opts] :as item}]
  (let [res  (if-let [custom (some-> opts :source)]
               custom
               (if-let [src (or  (get sources id)
                                 (get sources type)
                                 (get sources :default))]
                 src
                 (throw (ex-info "could not resolve source!"
                                 {:in {:item item :agenda/sources sources}}))))]
    (resolve-source resources-root res)))

;;try to use the item's custom source, otherwise look by id, otherwise
;;by type, otherwise by default.
(defn resolve-item [{:keys [get-source] :agenda/keys [sources] :as input-map}
                    {:keys [id type opts] :as item}]
  (get-source (closest-source input-map item))
  #_
  (if-let [custom (some-> opts :source)]
    (get-source custom)
    (if-let [src (or  (get sources id)
                      (get sources type)
                      (get sources :default))]
      (get-source src)
      (throw (ex-info "could not resolve source!"
                      {:in {:item item :agenda/sources sources}})))))


;;adapted from forge formatter.
;;Format Vignettes and FORGE maps as Demand data maps
(defn record->demand-record [{:keys [Quantity Duration StartDay SRC
                                     Priority Category Vignette Operation
                                     DemandGroup Overlap SourceFirst Tags
                                     OITitle]
                              :agenda/keys [id]}]
  {:Type         "DemandRecord" ;;Type - 0
   :Enabled      "TRUE" ;;Enabled - 1
   :Priority     (or Priority 1) ;;Priority - 2
   :Quantity     Quantity ;;Quantity (of SRCs) - 3
   :DemandIndex  0 ;;DemandIndex - 4
   :StartDay     StartDay ;;StartDay - 5
   :Duration     Duration ;;Duration - 6
   :Overlap      (or Overlap 45) ;;Overlap - 7
   :SRC          SRC     ;;SRC - 8
   :OITitle      (or OITitle "")
   :SourceFirst  (or SourceFirst "Uniform") ;;SourceFirst - 9
   :DemandGroup  (or DemandGroup Vignette "Ungrouped")
   :Vignette     (or Vignette Operation)
   :Operation    (or Operation Vignette)
   :Category     (or Category "Rotational")
   :Tags         (or Tags "{}")
   :agenda/id    id}) ;;for debugging information.


;;TODO pickup on col options
;;this is a supply demand thing.
;;maybe we call it vignette instead.
;;for rotational demands, we expect a table of SRC K
;;we just emit demand records for each one.

;;resolve a likely title field, commensurate with OITitle, Title, UNTDS
;;try to find exact matches then resort to case alternatives.
(defn title-field [xs]
  (let [match (fn [k]
                (let [ln (name k)
                      lower (clojure.string/lower-case ln)
                      upper (clojure.string/upper-case ln)]
                  (some #(when (or (= % k)
                                   (let [tgt (name %)]
                                     (or (= tgt ln)
                                         (= (clojure.string/lower-case tgt) lower)
                                         (= (clojure.string/upper-case tgt) upper))))
                           %) xs)))]
    (or (match :OITitle)
        (match :Title)
        (match :UNTDS))))

(defn vignette->demands [input-map item]
  (let [data     (resolve-item input-map item) ;;a table of backing data.
        colname  (or (some-> item :opts :column)
                     (item :id))
        col (keyword colname)
        title (title-field (tbl/get-fields data))
        data (if title data
                 (tbl/conj-field [title (vec (repeat (tbl/count-rows data)
                                                     "No Title Field<taa.agenda/vignette->demands>"))]
                                 data))]
    (->> (tbl/select-fields [:SRC col title] data)
         (tbl/rename-fields {col :Quantity title :OITitle})
         (tbl/table-records)
         (map (fn [r] (assoc r :Vignette colname))))))

(defmethod agenda-item->demands :rotational [input-map item]
  (vignette->demands input-map item))

;;how are fenced different?
;;this is identical.
(defmethod agenda-item->demands :fenced [input-map item]
  (when-not (and (= (item :region) :forward)
                 (-> (item :compo) #{:ac :rc :ng}))
    (throw (ex-info "malformed :fenced agenda item"
                    {:in item
                     :expected "item should have :region :forward, and :compo one-of #{:ac :ng :rc}"})))
  (vignette->demands input-map item))


;;cripped these directly from taa.capacity.
;;TODO migrate to utils, and reference in taa.capacity for legacy stuff.
;;cannibalization record, ripped from nonbog-record.
(def cannibalization-record
  {:Vignette "RC_NonBOG-War"
   :Type "DemandRecord"
   :Category "NonBOG-RC-Only"
   :Overlap 45
   :SourceFirst "NOT-AC-MIN"
   :Operation "RC_NonBOG-War"
   :Enabled "TRUE"
   :Demandindex "l"
   :Priority 4
   ;(keyword "Title 10_32") 10 ;;probably unnecessary.
   :Quantity nil
   :SRC nil
   :DemandGroup "RC_NonBOG-War"
   :OITitle "unnecessary"})

(defn hd-record [name] ;;already handled...
  (assoc cannibalization-record
         :Vignette name
         :Category "NonBOG"
         :Operation name
         :SourceFirst "NOT-AC-MIN"
         :Priority 1
         :DemandGroup name))

(defmethod agenda-item->demands :HD [input-map item]
  (->> (vignette->demands input-map item)
       (map #(merge (hd-record (item :id)) % ))))

;;rc-unavailable -> cannibalization
;;we compute unavailable percentages here (supply side handles that),
;;we really want the complement of the RCAvailable amount.  So we pull in
;;the supply from the data source columns and compute it directly.
(defmethod agenda-item->demands :rc-unavailable [input-map item]
  (let [data (resolve-item input-map item) ;;a table of backing data.
        colname  (or (some-> item :opts :column)
                     (item :id))
        col (keyword colname)]
    (if (not (tbl/has-field? col data))
      ;;supply default communicated from input-map or agenda item opts.
      (let [unav (or (input-map :default-rc-ratio)
                     (some-> item :opts :default-rc-ratio)
                     0.5)]
        (->> data
             (tbl/select-fields [:SRC :ARNG :USAR])
             (tbl/table-records)
             (map (fn [{:keys [SRC ARNG USAR] :as r}]
                    (merge cannibalization-record
                           {:SRC SRC :Quantity (long (* unav (+ ARNG USAR)))})))))
      (->> (tbl/select-fields [:SRC :ARNG :USAR col] data)
           (tbl/rename-fields {col :rcavail})
           (tbl/table-records)
           (map (fn [{:keys [SRC ARNG USAR rcavail]}]
                  (merge cannibalization-record
                         {:SRC SRC :Quantity (- (+ ARNG USAR) rcavail)})))))))


;;from forge formatter and m4plugin.
;;we'll just stand on top of legacy code, maybe replace it at somepoint since most
;;of the demand builder stuff is pretty defunct now.

;;TODO: flesh out demand record fields.
;;This gives us Title not OITitle, need additional cleanup.
;;Looks good overall though.  Same path that was being taken before,
;;just WAY simpler.
(defn src-by-day->records [path & {:keys [vignette] :or {vignette path}}]
  (let [input      (ff/read-forge (io/file-path path)) ;;polymorphic
        last-phase (last (sort (:phases input)))]
    (for [m (flatten (map #(ff/reduce-records (ff/->record % (:phases input))) (:data input)))]
      (-> (assoc m :DemandGroup vignette) (assoc :Vignette vignette)))))

;;FORGE demands are slightly different.
;;we try to leverage the legacy DemandBuilder functionality
;;as much as possible here, but do everything in-memory instead of
;;jamming intermediate files around.
;;FORGE processing is different.
;;We have an expected duration that comes from the data, vs. the stated
;;duration. For now, we'll throw a warxning if the duration doesn't match.
;;Also, we have opts for handling phiv separately.  By default, we treat it
;;as a separate DemandGroup for TAA.  We'll specify this in the input.
;;As opposed to our other table-based processing, we don't want to resolve
;;a table directly since SRC_By_Day is not a contiguous table, but a composition
;;of both the phase information and the time series data.  Instead of using our
;;memoized get-source like the others, we'll just do the normal resolve-item
;;to derive the actual path to use.

;;The FORGE rule is an example of where we allow the rule to determine if it should
;;override the default merge behavior.  In this case, we want the FORGE demands
;;to follow their original timeline, but be offset according to the StartDay in
;;the agenda rule, vs. overriding all the record's StartDay values with a naive
;;merge.  To accomplish this, the rule can set a :merged metadata entry to truthy
;;and the auto-merger downstream won't be invoked.  Further, we can just load
;;our own merge template here (without the StartDay or Duration included) and
;;merge on our own.  Arguably, that should be the default instead of having to
;;opt out of merging by convention.  TODO: revisit the opt-out vs. default
;;behavior of merging.
(defmethod agenda-item->demands :FORGE [input-map {:keys [id opts StartDay]  :as item}]
  (assert (some-> StartDay pos?) "Expected StartDay to be a positive int for :FORGE type!")
  (let [path      (closest-source input-map item) ;;path to forge file xlsx or tsv.
        merge-fn  (let [f (->merge-template (dissoc item :StartDay :Duration))] ;;Ignore temporal fields.
                    (fn forge-merger [drec]
                      (-> drec f (vary-meta assoc :merged true))))
        t0        (dec StartDay)
        phiv-fn (if-not (opts :separate-phase4?)
                  identity
                  (fn [{:keys [Vignette Operation] :as r}]
                    (assoc r :DemandGroup
                           (if (clojure.string/starts-with? Operation "PH IV")
                             (str Vignette "-PH IV")
                             Vignette))))]
    (->> (src-by-day->records path :vignette id)
         (map (fn [{:keys [StartDay] :as d}]
                (-> d
                    (clojure.set/rename-keys {:Title :OITitle})
                    (update :StartDay + t0)
                    (phiv-fn))))
         (mapv merge-fn))))

;;need to resolve path to project path or absolute path.
;;this is mildly crackheaded, but meh.
;;methods can override the default merge behavior for their agenda
;;item by associng :merged into the demand record's meta.
(defn agenda->demands [input-map agenda]
  ;;TODO add validation check for agenda.
  (let [get-source     (memoize (fn [source] ;;we pack this along for rules to reuse.
                                  (as-table (resolve-source
                                             (input-map :resources-root)
                                             source))))
        input-map      (assoc input-map :get-source get-source)
        compute-demand (fn [{:keys [id] :as item}]
                         (let [merge-fn (->merge-template item)]
                           (->> (agenda-item->demands input-map item)
                                (map (fn [m]
                                       (let [m (assoc m :agenda/id id)]
                                         (if (-> m meta :merged)
                                           m
                                           (merge-fn m))))))))]
  ;;something like this, but we'd like to make sure the records are ordered correctly according
  (->> agenda
       (mapcat compute-demand)
       (map record->demand-record)
       (filter (fn [{:keys [Quantity Duration]}]
                 (and (pos? Quantity) (pos? Duration)))))))


;;our refined input-map v2 definition:
;;allow resources to be defined absolute or root relative.
;;maybe we defined them specially as $root/....
;;testing
(comment

  #_  ;;probably doesn't exist here, but if it did...
  {:id "CampForwardRC" :type :fenced ;:source supply-demand
   :Priority 1  :StartDay 1 :Duration 1334 :Category "Forward" :SourceFirst "RC-MIN"
   :region "Forward"}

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

  (def agenda-21
  [;;Competition
   {:id  "Forward_Stationing" :type :fenced
    ;;infer that the following is to be merged.
    :Priority 1  :StartDay 1 :Duration 1334
    :Category "Forward" :SourceFirst "AC-MIN"
    :region :forward}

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
   :agenda/items    agenda-21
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
(def agenda-71
  (->> agenda-21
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
         :agenda/items agenda-71))

)


;;we'll allow optional arbitrary pre/post processing functions aking to
;;table-xform these are big guns to handle stuff at the project-level that we
;;can't express more simply in the agenda etc. f :: map of tables -> map of tables
;;design tbd, for now it's a hook site.

;:table-xform/pre    identity ;;optional
;:table-xform/post   identity ;;optional
;:table-xform/run    identity ;;optional

;;   :bin-forward? true
;;   :forward-names forward-map



;;obe
;;Option to use non-tabular SRC_by_Day sheet from FORGE in event more specific
;;phase timing is needed for corner cases
(comment

  
  (defn forgefile->records [filename]
    (let [vignette (clojure.string/replace (last (clojure.string/split filename #"FORGE_")) (str "." (io/fext filename)) "")
          input (read-forge filename)
          last-phase (last (sort (:phases input)))]
      (for [m (flatten (map #(reduce-records (->record % (:phases input))) (:data input)))]
        (-> (assoc m :DemandGroup vignette) (assoc :Vignette vignette)))))
  
  ;;basically just rip the phases from the first row of the sheet,
  ;;then the data from the rest
  ;;extract into phases.txt
  ;;gets the nth row of from excel file in sheet sheet-name
  (defn get-nth-row [xlsx sheet-name n]
    (-> xlsx
        (sheet-rows :sheets #{sheet-name})
        (get sheet-name)
        ex/contiguous-rows
        (nth n)
        ex/row->vec))

  ;;this is just dumping to forge txt file, not interesting.
  (defn forge->non-tab [forgefile dir sheetname scenario]
    (let [phases (get-nth-row forgefile sheetname 0)
          data   (get (ex/xlsx->tables forgefile :sheetnames [sheetname]
                                       :options {:default {:skip 1}}) sheetname)
          fields    (:fields data)
          outfile   (str (io/as-directory dir) scenario ".txt")
          line->tsv (fn [line] (str (apply str (for [v line] (str v "\t"))) "\n"))]
      (when (io/fexists? outfile) (clojure.java.io/delete-file outfile))
      (spit outfile (line->tsv phases) :append true)
      (spit outfile (line->tsv fields) :append true)
      (doseq [line (for [i (range (count (first (:columns data))))]
                     (map #(nth % i) (:columns data)))]
        (spit outfile (line->tsv line) :append true))))
)
