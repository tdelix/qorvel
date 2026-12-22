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


if __name__ == "__main__":
    unittest.main()
