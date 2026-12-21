import io
import sys
import unittest
from pathlib import Path
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from check_service_boundaries import RETIRED, check_bytes
from check_plugin_platform import check_online
from release_distribution import DeliveryError, require_delivery_configuration


class ServiceBoundaryTests(unittest.TestCase):
    def test_detects_binary_resource_and_nested_provider(self):
        for encoding in ("utf-16le", "ascii"):
            data = ("https://sub." + RETIRED[0].upper() + "/path").encode(encoding)
            with self.assertRaises(ValueError):
                check_bytes("resources.arsc", data)
            raw = io.BytesIO()
            with ZipFile(raw, "w") as package:
                package.writestr("index.js", data)
            with self.assertRaises(ValueError):
                check_bytes("fixture.eduplugin", raw.getvalue())

    def test_unconfigured_promotion_and_distribution_are_blocked(self):
        with self.assertRaisesRegex(DeliveryError, "Promotion blocked"):
            check_online()
        with self.assertRaisesRegex(DeliveryError, "disabled"):
            require_delivery_configuration()
