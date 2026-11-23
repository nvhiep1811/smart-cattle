"""Catch class double-balancing, source dominance and validation leakage."""
import copy
import math
import unittest


class V6SamplingTest(unittest.TestCase):
    def rows(self):
        return [dict(image_id=str(i), split='train', scope_label=label,
                     subtype=subtype, source_group=source)
                for i, (label, subtype, source) in enumerate([
                    ('IN_SCOPE', 'CATTLE_CONTEXT', 'a'),
                    ('IN_SCOPE', 'CATTLE_CONTEXT', 'a'),
                    ('IN_SCOPE', 'CATTLE_SKIN_CLOSEUP', 'b'),
                    ('OUT_OF_SCOPE', 'OTHER_ANIMAL', 'c'),
                    ('OUT_OF_SCOPE', 'OTHER_ANIMAL_UDDER_CONTEXT', 'd'),
                    ('OUT_OF_SCOPE', 'OTHER_ANIMAL', 'e')])]

    def test_hand_derived_weights_preserve_prior_and_equal_source_mass(self):
        from vision_scope_v6_sampling import training_probabilities
        rows = self.rows(); before = copy.deepcopy(rows)
        weights = training_probabilities(rows)
        # Uniform mass 1/8 each; hierarchical class=1/2, bucket=1/2.
        self.assertEqual(weights, [5/32, 5/32, 3/16, 5/32, 3/16, 5/32])
        self.assertAlmostEqual(sum(weights[:3]), .5)
        self.assertAlmostEqual(sum(weights), 1)
        self.assertEqual(training_probabilities(rows, mix=0), [1/6]*6)
        self.assertEqual(rows, before)

    def test_unequal_class_counts_are_not_rebalanced_again(self):
        from vision_scope_v6_sampling import training_probabilities
        rows = self.rows()[:4]
        p = training_probabilities(rows)
        self.assertAlmostEqual(sum(p[:3]), .75)
        self.assertAlmostEqual(p[3], .25)
        self.assertTrue(all(math.isfinite(w) and w > 0 for w in p))

    def test_bad_or_non_training_rows_fail_closed(self):
        from vision_scope_v6_sampling import training_probabilities
        mutations = [('split', 'val'), ('scope_label', 'UNRESOLVED'),
                     ('source_group', ''), ('subtype', 'UNMAPPED'), ('image_id', '1')]
        for field, value in mutations:
            rows=self.rows(); rows[0][field]=value
            with self.subTest(field=field), self.assertRaises(ValueError):
                training_probabilities(rows)
        for mix in (True, -.1, 1.1, float('nan')):
            with self.subTest(mix=mix), self.assertRaises(ValueError):
                training_probabilities(self.rows(), mix=mix)
        with self.assertRaises(ValueError): training_probabilities([])

    def test_full_locked_manifest_mapping_and_order_equivariance(self):
        from vision_scope_v6_sampling import training_probabilities
        subtypes={'IN_SCOPE': ['CATTLE_CONTEXT','CATTLE_SKIN_CLOSEUP','CATTLE_UDDER_CLOSEUP',
                              'CATTLE_UDDER_CONTEXT','CATTLE_UDDER_REGION'],
                  'OUT_OF_SCOPE': ['OTHER_ANIMAL','OTHER_ANIMAL_CONTEXT','OTHER_ANIMAL_UDDER_CONTEXT',
                                  'WILD_BOVINE_CONTEXT','SCENERY_OR_OBJECT','TEXT_OR_CHART',
                                  'ILLUSTRATION_OR_GRAPHIC','ILLUSTRATION_OR_TOY']}
        rows=[dict(image_id=subtype, split='train', scope_label=label, subtype=subtype,
                   source_group='source-'+subtype) for label, types in subtypes.items() for subtype in types]
        self.assertEqual(training_probabilities(rows), list(reversed(training_probabilities(list(reversed(rows))))))


if __name__ == '__main__': unittest.main()
