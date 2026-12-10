import unittest
from copy import deepcopy

from planning_pilot import allocate, planning, preferences


class PilotScoringTest(unittest.TestCase):
    def sample(self):
        roster = [{"uid": str(i), "stratum": "novice", "consent": True, "eligible": True} for i in range(8)]
        arms = allocate(roster, "fixture", "planning")
        self.assertEqual(arms, allocate(list(reversed(roster)), "fixture", "planning"))
        agent = next(x["uid"] for x in arms if x["arm"] == "AGENT")
        return agent, {"snapshotVersion": "fixture", "analysisSeed": 56, "asOfMs": 2401000,
                       "planningLimitMs": 60000, "assignments": arms, "attended": [agent], "timing": {},
                       "test": {"id": 71, "day": 7, "problemIds": [1, 2], "sealed": True,
                                "hintsDisabled": True, "excludedFromTraining": True, "startMs": 1000, "endMs": 2401000},
                       "judgments": [{"uid": agent, "source": "HOJ", "testId": 71, "pid": 1, "submitId": 5,
                                      "submittedMs": 1000, "observedMs": 9999, "verdict": "AC"}]}

    def test_primary_missing_rate_idempotent_solve_and_unknown_spend(self):
        uid, data = self.sample()
        data["judgments"].append(dict(data["judgments"][0], submitId=6))
        data["judgments"].append(dict(data["judgments"][0], pid=2, submitId=7, submittedMs=2401000, observedMs=2401000))
        result = planning(data)
        self.assertEqual(result["arms"]["AGENT"]["primary"], {"numerator": 1, "denominator": 8, "value": .125})
        self.assertEqual(result["arms"]["AGENT"]["medianTimeMs"], 60000)
        self.assertIsNone(result["planningGate"])
        self.assertIsNone(result["incrementalYuanPerRandomizedStudent"])
        self.assertEqual(result["arms"]["AGENT"]["attendees"]["denominator"], 2)
        self.assertFalse(result["learningGate"])

    def test_sealed_controls_and_duplicate_judgments(self):
        _, data = self.sample()
        data["judgments"] *= 2
        with self.assertRaises(ValueError):
            planning(data)
        data["test"]["hintsDisabled"] = False
        with self.assertRaises(ValueError):
            planning(data)

    def test_preference_missing_session_and_deletion_misuse(self):
        arms = [{"uid": "a", "arm": "CONTROL"}, {"uid": "b", "arm": "MEMORY"}]
        first = {"session": 1, "reentered": False, "hadValidPreference": True,
                 "violated": False, "usedDeletedPreference": False}
        events = {"a": [first, dict(first, session=2, reentered=True)],
                  "b": [first, dict(first, session=2)]}
        data = {"assignments": arms, "opportunities": events}
        self.assertTrue(preferences(data)["retain"])
        events["b"][1]["usedDeletedPreference"] = True
        self.assertFalse(preferences(data)["retain"])
        events["b"].pop()
        self.assertIsNone(preferences(data)["retain"])


if __name__ == "__main__":
    unittest.main()

