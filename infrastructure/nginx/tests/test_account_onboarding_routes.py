"""New public account routes must use the existing bounded authentication location."""
from pathlib import Path
import re
import unittest

NGINX = Path(__file__).resolve().parents[1]


class AccountOnboardingRouteContract(unittest.TestCase):
    def test_account_registration_routes_inherit_auth_body_limit(self):
        for config in ('nginx.conf', 'nginx.prod.conf'):
            text = (NGINX / config).read_text(encoding='utf-8')
            auth = re.search(r'location ~ (\^/api/v1/\(auth/[^\n]+) \{([^}]+)\}', text)
            self.assertIsNotNone(auth)
            self.assertIn('client_max_body_size 16k;', auth[2])
            for suffix in ('registrations', 'registrations/verify', 'registrations/resend'):
                with self.subTest(config=config, route=suffix):
                    self.assertIsNotNone(re.fullmatch(auth[1], '/api/v1/auth/' + suffix))
            self.assertIsNone(re.fullmatch(auth[1], '/api/v1/auth/registrations/unknown'))

    def test_setup_metadata_uses_bounded_location_without_catching_other_farm_routes(self):
        for config in ('nginx.conf', 'nginx.prod.conf'):
            text = (NGINX / config).read_text(encoding='utf-8')
            auth = re.search(r'location ~ (\^/api/v1/\(auth/[^\n]+) \{([^}]+)\}', text)
            self.assertIsNotNone(auth)
            self.assertIn('client_max_body_size 16k;', auth[2])
            with self.subTest(config=config):
                self.assertIsNotNone(re.fullmatch(auth[1], '/api/v1/farms/fixture/setup'))
                self.assertIsNone(re.fullmatch(auth[1], '/api/v1/farms/fixture/cattle'))

    def test_existing_membership_consent_has_its_own_small_body_routes(self):
        for config in ('nginx.conf', 'nginx.prod.conf'):
            text = (NGINX / config).read_text(encoding='utf-8')
            auth = re.search(r'location ~ (\^/api/v1/\(auth/[^\n]+) \{([^}]+)\}', text)
            self.assertIsNotNone(auth)
            self.assertIn('client_max_body_size 16k;', auth[2])
            for route in ('/api/v1/farms/fixture/worker-invitations',
                          '/api/v1/account/worker-invitations/accept',
                          '/api/v1/auth/worker-activations/accept',
                          '/api/v1/auth/worker-activations/preview'):
                with self.subTest(config=config, route=route):
                    self.assertIsNotNone(re.fullmatch(auth[1], route))
            self.assertIsNone(re.fullmatch(auth[1], '/api/v1/farms/fixture/worker-invitations/other'))


if __name__ == '__main__':
    unittest.main()
