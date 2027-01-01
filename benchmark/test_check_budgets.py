"""Tests of check-budgets.py: python3 -I benchmark/test_check_budgets.py"""
import contextlib
import importlib.util
import io
import json
import pathlib
import tempfile
import unittest

SPEC = importlib.util.spec_from_file_location("check_budgets", pathlib.Path(__file__).with_name("check-budgets.py"))
check_budgets = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(check_budgets)

# The 18th of the twenty in order is 1800, whatever the order they ran in; the median, 1050.
TWENTY = {"median": 1050, "runs": [100 * number for number in range(20, 0, -1)]}


class CheckBudgets(unittest.TestCase):

    def check(self, budget, metrics=None, sampled=None):
        """The exit code and the lines printed for one test of Macrobenchmark against one budget."""
        results = {"benchmarks": [{
            "className": "fictive.ZapBenchmark", "name": "zap", "metrics": metrics or {}, "sampledMetrics": sampled or {},
        }]}
        with tempfile.TemporaryDirectory() as directory:
            budgets, measured = pathlib.Path(directory, "budgets.tsv"), pathlib.Path(directory, "results.json")
            budgets.write_text("# comment\n" + budget + "\n", encoding="utf-8")
            measured.write_text(json.dumps(results), encoding="utf-8")
            printed = io.StringIO()
            with contextlib.redirect_stdout(printed):
                code = check_budgets.main(budgets, measured)
        return code, printed.getvalue()

    def test_a_p90_is_the_eighteenth_of_twenty_runs(self):
        code, printed = self.check("ZapBenchmark#zap\tZap.imageMs.P90\t1800\tno", {"Zap.imageMs": TWENTY})
        self.assertEqual(1, code)
        self.assertIn("OVER BUDGET ZapBenchmark#zap Zap.imageMs.P90: 1800 ms, budget 1800 ms", printed)
        code, printed = self.check("ZapBenchmark#zap\tZap.imageMs.P90\t1801\tno", {"Zap.imageMs": TWENTY})
        self.assertEqual(0, code)
        self.assertIn("ZapBenchmark#zap Zap.imageMs: median 1050 ms\n", printed)

    def test_a_p95_of_the_frames_is_the_one_of_the_run(self):
        frames = {"frameMs": {"P50": 17.0, "P95": 26.6, "runs": [[17.0, 26.6]]}}
        code, printed = self.check("ZapBenchmark#zap\tframeMs.P95\t33.4\tno", sampled=frames)
        self.assertEqual(0, code)
        self.assertIn("within budget ZapBenchmark#zap frameMs.P95: 26.6 ms < 33.4 ms", printed)
        self.assertEqual(1, self.check("ZapBenchmark#zap\tframeMs.P95\t26.6\tno", sampled=frames)[0])

    def test_a_budget_that_names_no_percentile_is_on_the_median(self):
        code, printed = self.check("ZapBenchmark#zap\tZap.imageMs\t1051\tno", {"Zap.imageMs": TWENTY})
        self.assertEqual(0, code)
        self.assertIn("within budget ZapBenchmark#zap Zap.imageMs: median 1050 ms < 1051 ms", printed)

    def test_a_calibrated_budget_is_tighter_whatever_its_figure(self):
        code, printed = self.check("ZapBenchmark#zap\tZap.imageMs.P90\t5400\tyes", {"Zap.imageMs": TWENTY})
        self.assertEqual(1, code)
        self.assertIn("budget 1800 ms", printed)

    def test_a_memory_is_in_megabytes(self):
        code, printed = self.check("ZapBenchmark#zap\tpssMaxMb\t300\tno", {"pssMaxMb": {"median": 180, "runs": [180]}})
        self.assertEqual(0, code)
        self.assertIn("within budget ZapBenchmark#zap pssMaxMb: median 180 MB < 300 MB", printed)

    def test_a_measure_that_is_not_there_fails(self):
        for test, measure in (("other", "Zap.imageMs"), ("other", "Zap.imageMs.P90"), ("zap", "frameMs.P95"), ("zap", "Zap.imageMs.P99")):
            code, printed = self.check(f"ZapBenchmark#{test}\t{measure}\t9000\tno", {"Zap.imageMs": TWENTY})
            self.assertEqual(1, code)
            self.assertIn(f"MISSING ZapBenchmark#{test} {measure}", printed)

    def run_with(self, previous_figures, metrics, budget="ZapBenchmark#zap\tZap.imageMs\t2000\tno"):
        results = {"benchmarks": [{"className": "fictive.ZapBenchmark", "name": "zap", "metrics": metrics, "sampledMetrics": {}, "totalRunTimeNs": 90e9}]}
        with tempfile.TemporaryDirectory() as directory:
            budgets, measured = pathlib.Path(directory, "budgets.tsv"), pathlib.Path(directory, "results.json")
            before, saved = pathlib.Path(directory, "before.tsv"), pathlib.Path(directory, "saved.tsv")
            budgets.write_text(budget + "\n", encoding="utf-8")
            measured.write_text(json.dumps(results), encoding="utf-8")
            before.write_text(previous_figures, encoding="utf-8")
            printed = io.StringIO()
            with contextlib.redirect_stdout(printed):
                code = check_budgets.main(budgets, measured, previous=before, save=saved)
            return code, printed.getvalue(), saved.read_text(encoding="utf-8")

    def test_a_figure_is_compared_with_the_previous_one_and_kept(self):
        code, printed, saved = self.run_with("ZapBenchmark#zap\tZap.imageMs\t800\n", {"Zap.imageMs": {"median": 1050, "runs": [1050]}})
        self.assertEqual(0, code)
        self.assertIn("versus previous ZapBenchmark#zap Zap.imageMs: 1050 ms, was 800 ms (+31%) WORSE", printed)
        self.assertEqual("ZapBenchmark#zap\tZap.imageMs\t1050\n", saved)
        _, printed, _ = self.run_with("ZapBenchmark#zap\tZap.imageMs\t1000\n", {"Zap.imageMs": {"median": 1050, "runs": [1050]}})
        self.assertIn("(+5%)\n", printed)

    def test_a_worse_figure_within_its_budget_never_fails(self):
        self.assertEqual(0, self.run_with("ZapBenchmark#zap\tZap.imageMs\t100\n", {"Zap.imageMs": {"median": 1050, "runs": [1050]}})[0])

    def test_the_time_each_test_took_is_printed(self):
        _, printed, _ = self.run_with("", {"Zap.imageMs": {"median": 1, "runs": [1]}})
        self.assertIn("run time ZapBenchmark#zap: 90 s", printed)


class BudgetsOfThePlan(unittest.TestCase):
    """Every budget of the bench the plan lists is in budgets.tsv, measured by the test that makes it."""

    PLAN = {
        ("ColdStartBenchmark#coldStartOnAnImportedList", "timeToFullDisplayMs"),
        ("ZapBenchmark#zapOverTheLocalStreams", "Zap.toFirstImageMs.P90"),
        ("GuideScrollBenchmark#scrollOfTheGuide", "frameDurationCpuMs.P95"),
        ("MemoryBenchmark#pssAfterFiveMinutesAndTwentyZaps", "pssMaxMb"),
        ("MemoryBenchmark#pssWithLibVlcAfterTwentyZaps", "pssMaxMb"),
        ("SourceImportBenchmark#importOfTenThousandChannels", "importMs"),
        ("GuideImportBenchmark#importOfTheGuide", "guideImportMs"),
        ("GuideImportBenchmark#importOfTheGuide", "javaHeapMaxMb"),
        ("EffectiveListBenchmark#listMadeAgainAfterAGesture", "EffectiveList.computeSumMs"),
        ("GuideScrollBenchmark#scrollOfTheGuide", "GuideWindow.readMaxMs"),
    }

    def test_none_is_missing(self):
        budgets = {(test, measure) for test, measure, _ in check_budgets.read_budgets(pathlib.Path(__file__).with_name("budgets.tsv"))}
        self.assertEqual(set(), self.PLAN - budgets)

    def test_the_window_of_the_guide_is_calibrated(self):
        limits = {(test, measure): limit for test, measure, limit in check_budgets.read_budgets(pathlib.Path(__file__).with_name("budgets.tsv"))}
        self.assertAlmostEqual(30 / check_budgets.CALIBRATION, limits[("GuideScrollBenchmark#scrollOfTheGuide", "GuideWindow.readMaxMs")])


if __name__ == "__main__":
    unittest.main()
