"""Checks the medians of the bench against benchmark/budgets.tsv.

    python3 -I benchmark/check-budgets.py <budgets.tsv> <Macrobenchmark JSON>...

Prints one line per measure, then exits 0 only if every budgeted measure is there and its median below its budget. A budget on
`frameDurationCpuMs.P95` is on the 95th percentile of the frames of the run, not on a median.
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
    return "MB" if measure.endswith("Mb") else "frames" if measure == "frameCount" else "ms"


def shown(value, measure):
    """A figure with its unit; a decimal under 100, where a budget of 33.4 ms is not a budget of 33."""
    return f"{value:.1f} {unit(measure)}" if value < 100 else f"{value:.0f} {unit(measure)}"


def main(budgets_path, *results):
    medians = read_medians(results)
    budgets = read_budgets(budgets_path)
    held = True
    samples = read_samples(results)
    # A percentile of the frames of the whole run is budgeted as a measure of its own: frameDurationCpuMs.P95.
    figures = dict(medians)
    for (test, measure), percentiles in samples.items():
        for name, value in percentiles.items():
            figures[(test, f"{measure}.{name}")] = value
    for (test, measure), percentiles in sorted(samples.items()):
        print(f"{test} {measure}: " + ", ".join(f"{name} {value:.0f} {unit(measure)}" for name, value in sorted(percentiles.items())))
    for (test, measure), median in sorted(medians.items()):
        print(f"{test} {measure}: median {median:.0f} {unit(measure)}")
    for test, measure, limit in budgets:
        figure = figures.get((test, measure))
        kind = "" if "." in measure else "median "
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
