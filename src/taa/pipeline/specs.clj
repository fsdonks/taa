;;useful specs for validating inputs and helping
;;provide useful error messages via expound.
(ns taa.pipeline.specs)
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
