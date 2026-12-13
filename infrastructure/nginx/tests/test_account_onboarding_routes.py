"""New public account routes must use the existing bounded authentication location."""
from pathlib import Path
import re
import unittest

NGINX = Path(__file__).resolve().parents[1]


class AccountOnboardingRouteContract(unittest.TestCase):
    def test_installation_routes_are_bounded_without_catching_unknown_actions(self):
        for config in ('nginx.conf', 'nginx.prod.conf'):
            text = (NGINX / config).read_text(encoding='utf-8')
            auth = re.search(r'location ~ (\^/api/v1/\(auth/[^\n]+) \{([^}]+)\}', text)
            self.assertIsNotNone(auth)
            self.assertIn('client_max_body_size 16k;', auth[2])
            with self.subTest(config=config):
                for suffix in ('fixture', 'fixture/secret-rotations'):
                    self.assertIsNotNone(re.fullmatch(auth[1], '/api/v1/notification-installations/' + suffix))
                self.assertIsNone(re.fullmatch(auth[1], '/api/v1/notification-installations'))
                self.assertIsNone(re.fullmatch(auth[1], '/api/v1/notification-installations/fixture/unknown'))

    def test_account_registration_routes_inherit_auth_body_limit(self):
        for config in ('nginx.conf', 'nginx.prod.conf'):
            text = (NGINX / config).read_text(encoding='utf-8')
            auth = re.search(r'location ~ (\^/api/v1/\(auth/[^\n]+) \{([^}]+)\}', text)
            self.assertIsNotNone(auth)
            self.assertIn('client_max_body_size 16k;', auth[2])
            for suffix in ('registrations', 'registrations/verify', 'registrations/resend',
                           'email/verification/preview', 'email/verification/confirm', 'email/verification/resend'):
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

    def test_upgrade_quote_uses_small_body_route_without_catching_other_subscription_routes(self):
        for config in ('nginx.conf', 'nginx.prod.conf'):
            text = (NGINX / config).read_text(encoding='utf-8')
            auth = re.search(r'location ~ (\^/api/v1/\(auth/[^\n]+) \{([^}]+)\}', text)
            self.assertIsNotNone(auth)
            self.assertIn('client_max_body_size 16k;', auth[2])
            with self.subTest(config=config):
                self.assertIsNotNone(re.fullmatch(auth[1], '/api/v1/farms/fixture/subscription/upgrade-quotes'))
                self.assertIsNotNone(re.fullmatch(auth[1], '/api/v1/farms/fixture/subscription/upgrade-quotes/quote/accept'))
                self.assertIsNotNone(re.fullmatch(auth[1], '/api/v1/farms/fixture/subscription/upgrade-quotes/quote/checkout'))
                self.assertIsNone(re.fullmatch(auth[1], '/api/v1/farms/fixture/subscription/upgrade-quotes/quote/application'))
                self.assertIsNone(re.fullmatch(auth[1], '/api/v1/farms/fixture/subscription/orders'))
                self.assertIsNone(re.fullmatch(auth[1], '/api/v1/farms/fixture/subscription/upgrade-quotes/quote'))

    def test_paid_resolution_writes_have_small_body_limits_in_both_gateways(self):
        for config in ('nginx.conf', 'nginx.prod.conf'):
            text = (NGINX / config).read_text(encoding='utf-8')
            auth = re.search(r'location ~ (\^/api/v1/\(auth/[^\n]+) \{([^}]+)\}', text)
            self.assertIsNotNone(auth)
            self.assertIn('client_max_body_size 16k;', auth[2])
            with self.subTest(config=config):
                self.assertIsNotNone(re.fullmatch(auth[1], '/api/v1/farms/farm/subscription/orders/order/payment-resolution'))
                self.assertIsNotNone(re.fullmatch(auth[1], '/api/v1/admin/payments/resolutions/farm/order/confirm'))
                self.assertIsNotNone(re.fullmatch(auth[1], '/api/v1/admin/payments/resolutions/farm/order/refund-record'))
                self.assertIsNone(re.fullmatch(auth[1], '/api/v1/admin/payments/resolutions/farm/order/other'))


if __name__ == '__main__':
    unittest.main()
