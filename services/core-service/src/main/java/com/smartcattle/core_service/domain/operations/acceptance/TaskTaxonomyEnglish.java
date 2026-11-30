package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy.Catalog;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy.Evidence;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy.Group;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy.Type;

import java.util.List;
import java.util.Map;

/** English wording of the task taxonomy, keyed like TaskTaxonomy.CATALOG; keys, kinds and levels never change. */
final class TaskTaxonomyEnglish {
    private TaskTaxonomyEnglish() {}

    private static final Map<String, String> GROUPS = Map.of("life", "Cattle life cycle", "vet", "Veterinary",
            "stock", "Store", "care", "Care", "measure", "Measuring", "site", "Site & odd jobs");

    /** key → name, target, then one label per evidence item in catalog order. */
    private static final Map<String, List<String>> TYPES = Map.ofEntries(
            Map.entry("intake", List.of("Cattle intake", "Head", "Ear tag of each", "Weight of each", "Temperature of each",
                    "Condition and barn of each")),
            Map.entry("move", List.of("Move barn", "Head", "Ear tag")),
            Map.entry("sell", List.of("Sale", "Head / lot", "Weigh ticket", "Price, buyer")),
            Map.entry("cull", List.of("Culling", "Head", "Vet report", "Photo, location")),
            Map.entry("vacc", List.of("Vaccination", "Lot / head", "Vial label", "Drug batch no.", "Each cow's vaccination photo")),
            Map.entry("deworm", List.of("Deworming, routine drugs", "Lot / head", "Ear tag", "Dose")),
            Map.entry("exam", List.of("Health check", "Head", "Symptoms", "Photo")),
            Map.entry("treat", List.of("Treatment", "Head", "Drug, dose")),
            Map.entry("stockin", List.of("Stock in", "Item", "Quantity received", "Receipt, invoice photo", "Goods received")),
            Map.entry("stockcount", List.of("Stock count", "Store", "Count")),
            Map.entry("feed", List.of("Feeding", "Barn", "Trough photo before", "Trough left or empty", "Bags poured",
                    "Photo of the bags poured")),
            Map.entry("water", List.of("Water, troughs", "Barn", "Trough photo before filling", "Water left or gone",
                    "Trough photo after filling")),
            Map.entry("clean", List.of("Barn cleaning", "Barn", "Barn floor photo before cleaning", "Barn floor photo after cleaning")),
            Map.entry("bath", List.of("Bathing", "Head / lot", "Photo of each after bathing")),
            Map.entry("hoof", List.of("Hoof trimming", "Head / lot", "Hoof photo of each")),
            Map.entry("readings", List.of("Readings update", "Head / lot", "Attached photos", "Separation photo")),
            Map.entry("herdcheck", List.of("Herd check", "Lot")),
            Map.entry("sanit", List.of("Sanitise, disinfect", "Area", "Photo before spraying", "Photo after spraying")),
            Map.entry("other", List.of("Other work", "Area", "Photo")));

    static final Catalog CATALOG = translate(TaskTaxonomy.CATALOG);

    private static Catalog translate(Catalog source) {
        List<Group> groups = source.groups().stream()
                .map(g -> new Group(g.key(), GROUPS.get(g.key()), g.color())).toList();
        List<Type> types = source.types().stream().map(t -> {
            List<String> words = TYPES.get(t.key());
            if (words == null || words.size() != 2 + t.evidence().size())
                throw new IllegalStateException("English task taxonomy is out of step for " + t.key());
            List<Evidence> evidence = new java.util.ArrayList<>();
            for (int i = 0; i < t.evidence().size(); i++) {
                Evidence e = t.evidence().get(i);
                evidence.add(new Evidence(e.kind(), words.get(2 + i), e.optional()));
            }
            return new Type(t.key(), t.group(), words.get(0), words.get(1), t.reviewLevel(), List.copyOf(evidence), t.subject());
        }).toList();
        return new Catalog(groups, types, source.evidenceKinds(), source.reviewLevels());
    }
}
