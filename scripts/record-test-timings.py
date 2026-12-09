#!/usr/bin/env python3
"""Record what the next run's test shard plan needs: each test class's seconds and its Spring context group.

Reads the merged shard results (build/test-results/test/*.xml), the contexts every test JVM
reported (build/metrics/test-contexts/*.jsonl, one file per JVM, one line per test class that
finished on a loaded context), and the timings this run was planned with
(planned-timings/test-timings.tsv). Writes test-timings.tsv with three columns: the class, its
seconds averaged with the planned ones, and the group of classes that share a Spring context,
named after the group's first class.

A JVM shows that two classes share a context when both finish on the same one. Classes of one
group split across a shard's two JVMs, so one run never sees the whole group: the planned group
is carried over unless a JVM ran two of its classes on different contexts, which means the
group's configuration has since diverged.
"""

import collections
import glob
import json
import pathlib
import xml.etree.ElementTree as ET


def class_seconds():
    seconds = collections.Counter()
    for result in glob.glob("build/test-results/test/*.xml"):
        suite = ET.parse(result).getroot()
        seconds[suite.get("name").split("$")[0].replace(".", "/")] += float(suite.get("time", 0))
    return seconds


def planned_timings():
    planned = {}
    for line in pathlib.Path("planned-timings/test-timings.tsv").read_text().splitlines():
        if line:
            columns = line.split("\t")
            planned[columns[0]] = (float(columns[1]), columns[2] if len(columns) > 2 else columns[0])
    return planned


def contexts_by_jvm():
    jvms = []
    for report in glob.glob("build/metrics/test-contexts/*.jsonl"):
        sharings = [json.loads(line) for line in pathlib.Path(report).read_text().splitlines()]
        jvms.append([(sharing["testClass"], sharing["context"]) for sharing in sharings])
    return jvms


class Groups:
    def __init__(self):
        self.parent = {}

    def find(self, test_class):
        self.parent.setdefault(test_class, test_class)
        while self.parent[test_class] != test_class:
            self.parent[test_class] = self.parent[self.parent[test_class]]
            test_class = self.parent[test_class]
        return test_class

    def join(self, test_classes):
        roots = [self.find(test_class) for test_class in test_classes]
        for root in roots[1:]:
            self.parent[root] = roots[0]


def spring_context_groups(planned, jvms):
    groups = Groups()
    for sharings in jvms:
        classes_of_context = collections.defaultdict(list)
        for test_class, context in sharings:
            classes_of_context[context].append(test_class)
        for test_classes in classes_of_context.values():
            groups.join(test_classes)
    planned_groups = collections.defaultdict(set)
    for test_class, (_, group) in planned.items():
        planned_groups[group].add(test_class)
    for members in planned_groups.values():
        diverged = any(
            len({context for test_class, context in sharings if test_class in members}) > 1
            for sharings in jvms
        )
        if len(members) > 1 and not diverged:
            groups.join(sorted(members))
    return groups


def main():
    seconds = class_seconds()
    planned = planned_timings()
    groups = spring_context_groups(planned, contexts_by_jvm())
    members = collections.defaultdict(list)
    for test_class in seconds:
        members[groups.find(test_class)].append(test_class)
    group_name = {test_class: min(group) for group in members.values() for test_class in group}
    with open("test-timings.tsv", "w") as timings:
        for test_class, total in sorted(seconds.items()):
            averaged = (total + planned[test_class][0]) / 2 if test_class in planned else total
            timings.write(f"{test_class}\t{averaged:.3f}\t{group_name[test_class]}\n")


if __name__ == "__main__":
    main()
