import json
import unittest
from check_emergency import ROOT, validate


class EmergencyDataCheck(unittest.TestCase):
    def setUp(self):
        self.data = json.loads((ROOT / "catalog.json").read_text("utf-8"))
        self.places = json.loads((ROOT / "places.json").read_text("utf-8"))

    def test_real_bundle(self):
        self.assertEqual(validate(self.data, self.places)[0], 29)

    def test_long_card_rejected(self):
        self.data["situations"][0]["flow"][0]["body"]["zh"] = "字" * 65
        with self.assertRaises(AssertionError):
            validate(self.data, self.places)

    def test_ninth_option_rejected(self):
        p = self.data["situations"][0]["flow"][0]
        p["choices"] = [{"label": {"zh": "选项", "en": "Choice"}, "target": "collapse#cpr"}] * 9
        with self.assertRaises(AssertionError):
            validate(self.data, self.places)

    def test_broken_transition_rejected(self):
        self.data["situations"][0]["flow"][0]["next"] = "collapse#missing"
        with self.assertRaises(AssertionError):
            validate(self.data, self.places)

    def test_distant_or_duplicate_place_rejected(self):
        self.places["places"][0]["lat"] = 30
        with self.assertRaises(AssertionError):
            validate(self.data, self.places)


if __name__ == "__main__":
    unittest.main()
