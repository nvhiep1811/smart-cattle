"""Pure manifest validation; no .env, database or network use."""

import copy
import unittest
from tools.database.account_farm_cutover import build_manifest, validate_manifest


class AccountFarmCutoverManifestTests(unittest.TestCase):
    farms = [
        {'farmId': '00000000-0000-0000-0000-000000000002',
         'ownerUserId': '00000000-0000-0000-0000-000000000004'},
        {'farmId': '00000000-0000-0000-0000-000000000001',
         'ownerUserId': '00000000-0000-0000-0000-000000000003'},
    ]

    def test_manifest_is_order_independent_and_does_not_mutate_the_inventory(self):
        original = copy.deepcopy(self.farms)
        first = build_manifest(self.farms, '2026-11-08T00:00:00Z')
        second = build_manifest(list(reversed(self.farms)), '2026-11-08T00:00:00Z')
        self.assertEqual(first, second)
        self.assertEqual(self.farms, original)
        self.assertEqual(validate_manifest(first), first)

    def test_modified_farm_or_cutoff_is_rejected(self):
        original = build_manifest(self.farms, '2026-11-08T00:00:00Z')
        for field in ('farm', 'cutoff', 'count', 'extra'):
            changed = copy.deepcopy(original)
            if field == 'farm':
                changed['farms'][0]['ownerUserId'] = '00000000-0000-0000-0000-000000000099'
            elif field == 'cutoff':
                changed['cutoff'] = '2026-11-09T00:00:00Z'
            elif field == 'count':
                changed['farmCount'] = 500
            else:
                changed['extra'] = 'not allowed'
            with self.subTest(field=field), self.assertRaises(ValueError):
                validate_manifest(changed)

    def test_duplicate_farm_and_missing_owner_are_rejected(self):
        for farms in ([self.farms[0], self.farms[0]], [{'farmId': self.farms[0]['farmId']}],
                      [{'farmId': "';DROP TABLE farms;--", 'ownerUserId': self.farms[0]['ownerUserId']}]):
            with self.subTest(farms=farms), self.assertRaises(ValueError):
                build_manifest(farms, '2026-11-08T00:00:00Z')

    def test_invalid_or_naive_cutoff_and_excessive_inventory_are_rejected(self):
        for cutoff in ('2026-11-08', 'not a date', '2026-11-08T00:00:00+07:00'):
            with self.subTest(cutoff=cutoff), self.assertRaises(ValueError):
                build_manifest(self.farms, cutoff)
        with self.assertRaises(ValueError):
            build_manifest(self.farms, '2026-11-08T00:00:00Z', maximum_farms=1)


if __name__ == '__main__':
    unittest.main()
