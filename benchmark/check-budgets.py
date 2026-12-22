"""Checks the measures of the bench against benchmark/budgets.tsv.

    python3 -I benchmark/check-budgets.py <budgets.tsv> <Macrobenchmark JSON>...

Prints one line per measure, then exits 0 only if every budgeted measure is there and below its budget. A budget is on the median
of the runs, or on a percentile when its measure ends in one: frameDurationCpuMs.P95 is on the frames of the run, as Macrobenchmark
gives it, and Zap.toFirstImageMs.P90 on the runs.
"""
import json
import math
import re
import sys

# Until the emulator is compared with the Formuler: the budgets bound by the processor are this many times tighter here.
CALIBRATION = 3

# The end of the name of a budget that is on a percentile.
PERCENTILE = re.compile(r"\.P\d+$")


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


def p90(runs):
    """The smallest run that nine out of ten do not exceed: one that was measured, never one worked out between two."""
    return sorted(runs)[math.ceil(0.9 * len(runs)) - 1]


def read_measures(paths):
    """The median of each measure, and its runs."""
    measures = {}
    for path in paths:
        with open(path, encoding="utf-8") as results:
            for benchmark in json.load(results).get("benchmarks", []):
                test = benchmark["className"].rsplit(".", 1)[-1] + "#" + benchmark["name"]
                for measure, values in benchmark.get("metrics", {}).items():
                    measures[(test, measure)] = values
    return measures


def read_samples(paths):
    """The percentiles of the measures taken sample by sample (frame durations), as the run printed them."""
    samples = {}
    for path in paths:
        with open(path, encoding="utf-8") as results:
            for benchmark in json.load(results).get("benchmarks", []):
                test = benchmark["className"].rsplit(".", 1)[-1] + "#" + benchmark["name"]
                for measure, values in benchmark.get("sampledMetrics", {}).items():
                    samples[(test, measure)] = {name: value for name, value in values.items() if name.startswith("P")}
    return samples


def unit(measure):
    """A measure that ends in Mb is in megabytes, in Count a number of things, any other in milliseconds."""
    measure = PERCENTILE.sub("", measure)
    return "MB" if measure.endswith("Mb") else "frames" if measure == "frameCount" else "times" if measure.endswith("Count") else "ms"


def shown(value, measure):
    """A figure with its unit; a decimal under 100, where a budget of 33.4 ms is not a budget of 33."""
    return f"{value:.1f} {unit(measure)}" if value < 100 else f"{value:.0f} {unit(measure)}"


def main(budgets_path, *results):
    measures = read_measures(results)
    budgets = read_budgets(budgets_path)
    held = True
    samples = read_samples(results)
    figures = {}
    for (test, measure), values in measures.items():
        figures[(test, measure)] = values["median"]
        figures[(test, f"{measure}.P90")] = p90(values["runs"])
    for (test, measure), percentiles in samples.items():
        for name, value in percentiles.items():
            figures[(test, f"{measure}.{name}")] = value
    for (test, measure), percentiles in sorted(samples.items()):
        print(f"{test} {measure}: " + ", ".join(f"{name} {value:.0f} {unit(measure)}" for name, value in sorted(percentiles.items())))
    for test, measure in sorted(measures):
        print(f"{test} {measure}: median {figures[(test, measure)]:.0f} {unit(measure)}")
    for test, measure, limit in budgets:
        figure = figures.get((test, measure))
        kind = "" if PERCENTILE.search(measure) else "median "
        if figure is None:
            print(f"MISSING {test} {measure}: no measure, budget {shown(limit, measure)}")
            held = False
        elif figure >= limit:
            print(f"OVER BUDGET {test} {measure}: {kind}{shown(figure, measure)}, budget {shown(limit, measure)}")
            held = False
        else:
            print(f"within budget {test} {measure}: {kind}{shown(figure, measure)} < {shown(limit, measure)}")
    return 0 if held else 1


if __name__ == "__main__":
    if len(sys.argv) < 2:
        raise SystemExit(__doc__)
    sys.exit(main(sys.argv[1], *sys.argv[2:]))
