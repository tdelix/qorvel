"""Checks the measures of the bench against benchmark/budgets.tsv.

    python3 -I benchmark/check-budgets.py [--save <figures.tsv>] [--previous <figures.tsv>] <budgets.tsv> <Macrobenchmark JSON>...

Prints one line per measure, then exits 0 only if every budgeted measure is there and below its budget. --save keeps the figure of each
budget (test, measure, value) for the next time; --previous compares this time's with those, one line each, and says WORSE for a figure
more than a quarter above: a word to read, never a failure, since only a budget blocks. A budget is on the median
of the runs, or on a percentile when its measure ends in one: frameDurationCpuMs.P95 is on the frames of the run, as Macrobenchmark
gives it, and Zap.toFirstImageMs.P90 on the runs.
"""
import json
import math
import re
import sys

# Until the emulator is compared with the Formuler: the budgets bound by the processor are this many times tighter here.
CALIBRATION = 3

# A figure this much above the previous one is said to be worse; the emulator's own noise stays below.
WORSE = 1.25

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


def read_previous(path):
    previous = {}
    with open(path, encoding="utf-8") as lines:
        for line in lines:
            test, measure, value = line.rstrip("\n").split("\t")
            previous[(test, measure)] = float(value)
    return previous


def read_run_times(paths):
    """Seconds each test took, from Macrobenchmark's own count: what there is to gain by shortening the bench."""
    times = {}
    for path in paths:
        with open(path, encoding="utf-8") as results:
            for benchmark in json.load(results).get("benchmarks", []):
                if "totalRunTimeNs" in benchmark:
                    times[benchmark["className"].rsplit(".", 1)[-1] + "#" + benchmark["name"]] = benchmark["totalRunTimeNs"] / 1e9
    return times


def main(budgets_path, *results, previous=None, save=None):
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
    for test, seconds in sorted(read_run_times(results).items()):
        print(f"run time {test}: {seconds:.0f} s")
    before = read_previous(previous) if previous else {}
    kept = []
    for test, measure, limit in budgets:
        figure = figures.get((test, measure))
        if figure is not None:
            kept.append(f"{test}\t{measure}\t{figure}")
            if (test, measure) in before and before[(test, measure)] > 0:
                ratio = figure / before[(test, measure)]
                word = " WORSE" if ratio > WORSE else ""
                print(f"versus previous {test} {measure}: {shown(figure, measure)}, was {shown(before[(test, measure)], measure)} ({ratio - 1:+.0%}){word}")
        kind = "" if PERCENTILE.search(measure) else "median "
        if figure is None:
            print(f"MISSING {test} {measure}: no measure, budget {shown(limit, measure)}")
            held = False
        elif figure >= limit:
            print(f"OVER BUDGET {test} {measure}: {kind}{shown(figure, measure)}, budget {shown(limit, measure)}")
            held = False
        else:
            print(f"within budget {test} {measure}: {kind}{shown(figure, measure)} < {shown(limit, measure)}")
    if save:
        with open(save, "w", encoding="utf-8") as figures_file:
            figures_file.write("\n".join(kept) + "\n")
    return 0 if held else 1


if __name__ == "__main__":
    arguments = sys.argv[1:]
    options = {}
    while len(arguments) >= 2 and arguments[0] in ("--save", "--previous"):
        options[arguments[0][2:]] = arguments[1]
        arguments = arguments[2:]
    if not arguments:
        raise SystemExit(__doc__)
    sys.exit(main(arguments[0], *arguments[1:], **options))
