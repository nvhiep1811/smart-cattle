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
            Map.entry("intake", List.of("Receive cattle", "New lot", "Weight", "Ear tag", "Papers", "Photo")),
            Map.entry("move", List.of("Move barn", "Head", "Ear tag")),
            Map.entry("sell", List.of("Sale", "Head / lot", "Weigh ticket", "Price, buyer")),
            Map.entry("dead", List.of("Cattle death", "Head", "Photo", "Cause")),
            Map.entry("cull", List.of("Culling", "Head", "Vet report", "Photo, location")),
            Map.entry("vacc", List.of("Vaccination", "Lot / head", "Ear tag", "Drug batch no.", "Video")),
            Map.entry("deworm", List.of("Deworming, routine drugs", "Lot / head", "Ear tag", "Dose")),
            Map.entry("exam", List.of("Health check", "Head", "Symptoms", "Photo")),
            Map.entry("treat", List.of("Treatment", "Head", "Drug, dose")),
            Map.entry("iso", List.of("Isolate, return", "Head", "Ear tag")),
            Map.entry("stockin", List.of("Stock in", "Item", "Quantity", "Invoice")),
            Map.entry("stockcount", List.of("Stock count", "Store", "Count")),
            Map.entry("feed", List.of("Feeding", "Barn", "Feed taken from store (bags)", "Trough photo before",
                    "Bags poured", "Trough photo after", "Leftover photo after 2 hours")),
            Map.entry("water", List.of("Water, troughs", "Barn", "Trough clean and full")),
            Map.entry("clean", List.of("Barn cleaning", "Barn", "Barn floor photo")),
            Map.entry("groom", List.of("Wash, brush, hoof trim", "Barn", "Head count")),
            Map.entry("temp", List.of("Temperature check", "Head", "Temperature per head", "Photo of the highest fever")),
            Map.entry("weigh", List.of("Routine weighing", "Head", "Kg per head")),
            Map.entry("skin", List.of("AI skin scan", "Head", "Scan photo")),
            Map.entry("headcount", List.of("Herd count", "Barn", "Count")),
            Map.entry("repair", List.of("Repair", "Area", "Photo before, after", "Tested, works normally")),
            Map.entry("sanit", List.of("Sanitise, disinfect", "Area", "Photo")),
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
            return new Type(t.key(), t.group(), words.get(0), words.get(1), t.reviewLevel(), List.copyOf(evidence));
        }).toList();
        return new Catalog(groups, types, source.evidenceKinds(), source.reviewLevels());
    }
}
