"""Checks the medians of the bench against benchmark/budgets.tsv.

    python3 -I benchmark/check-budgets.py <budgets.tsv> <Macrobenchmark JSON>...

Prints one line per measure, then exits 0 only if every budgeted measure is there and its median below its budget.
"""
import json
import sys

# Until the emulator is compared with the Formuler: the budgets bound by the processor are this many times tighter here.
CALIBRATION = 3


def read_budgets(path):
    budgets = []
    with open(path, encoding="utf-8") as lines:
        for line in lines:
            if not line.strip() or line.startswith("#"):
                continue
            test, measure, budget, calibrated = line.rstrip("\n").split("\t")
            if calibrated not in ("yes", "no"):
                raise SystemExit(f"calibrated must be yes or no: {line.strip()}")
            limit = float(budget) / (CALIBRATION if calibrated == "yes" else 1)
            budgets.append((test, measure, limit))
    return budgets


def read_medians(paths):
    medians = {}
    for path in paths:
        with open(path, encoding="utf-8") as results:
            for benchmark in json.load(results).get("benchmarks", []):
                test = benchmark["className"].rsplit(".", 1)[-1] + "#" + benchmark["name"]
                for measure, values in benchmark.get("metrics", {}).items():
                    medians[(test, measure)] = values["median"]
    return medians


def main(budgets_path, *results):
    medians = read_medians(results)
    budgets = read_budgets(budgets_path)
    held = True
    for (test, measure), median in sorted(medians.items()):
        print(f"{test} {measure}: median {median:.0f} ms")
    for test, measure, limit in budgets:
        median = medians.get((test, measure))
        if median is None:
            print(f"MISSING {test} {measure}: no measure, budget {limit:.0f} ms")
            held = False
        elif median >= limit:
            print(f"OVER BUDGET {test} {measure}: median {median:.0f} ms, budget {limit:.0f} ms")
            held = False
        else:
            print(f"within budget {test} {measure}: median {median:.0f} ms < {limit:.0f} ms")
    return 0 if held else 1


if __name__ == "__main__":
    if len(sys.argv) < 2:
        raise SystemExit(__doc__)
    sys.exit(main(sys.argv[1], *sys.argv[2:]))
