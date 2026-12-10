#!/usr/bin/env python3
"""Record what the next run's test shard plan needs: each test class's seconds and its Spring context group.

Reads the merged results of every test JVM (build/test-results/*/*.xml), the timings this run was planned
with (planned-timings/test-timings.tsv), and the groups the springContextGroups task found
(build/metrics/spring-context-groups.tsv: a test class and the number of a group of classes whose
Spring context configurations are equal, so Spring runs them all on one cached context). Writes
test-timings.tsv with four columns: the class, its seconds without the Spring context starts it
happened to run first for, its group, named after the group's first class, and the seconds the
group's context takes to start. The planner charges that start once to every test JVM it gives
the group to, wherever the classes run in it. Both kinds of seconds are averaged with the planned
ones.

A top-level class whose nested classes sit in different groups joins those groups into one, since
the planner must keep all of them with it.
"""

import collections
import glob
import pathlib
import re
import statistics
import xml.etree.ElementTree as ET

SPRING_CONTEXT_STARTED = re.compile(r"Started \S+ in ([\d.]+) seconds")


def class_seconds_and_context_starts():
    seconds = collections.Counter()
    context_starts = collections.defaultdict(list)
    for result in glob.glob("build/test-results/*/*.xml"):
        suite = ET.parse(result).getroot()
        test_class = class_name(suite).split("$")[0].replace(".", "/")
        output = "".join(element.text or "" for element in suite.iter("system-out"))
        starts = [float(start) for start in SPRING_CONTEXT_STARTED.findall(output)]
        seconds[test_class] += max(0.0, float(suite.get("time", 0)) - sum(starts))
        context_starts[test_class] += starts
    return seconds, context_starts


def class_name(suite):
    first_test = suite.find("testcase")
    return suite.get("name") if first_test is None else first_test.get("classname")


def planned_timings():
    return [
        line.split("\t")
        for line in pathlib.Path("planned-timings/test-timings.tsv").read_text().splitlines()
        if line
    ]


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


def spring_context_groups():
    classes_of_group = collections.defaultdict(list)
    for line in pathlib.Path("build/metrics/spring-context-groups.tsv").read_text().splitlines():
        test_class, group = line.split("\t")
        classes_of_group[group].append(test_class)
    groups = Groups()
    for test_classes in classes_of_group.values():
        groups.join(test_classes)
    return groups


def averaged(recorded, planned):
    return recorded if planned is None else (recorded + planned) / 2


def main():
    seconds, context_starts = class_seconds_and_context_starts()
    planned = planned_timings()
    planned_seconds = {columns[0]: float(columns[1]) for columns in planned}
    planned_context_start = {columns[2]: float(columns[3]) for columns in planned}
    groups = spring_context_groups()
    members = collections.defaultdict(list)
    for test_class in seconds:
        members[groups.find(test_class)].append(test_class)
    group_name = {test_class: min(group) for group in members.values() for test_class in group}
    starts_of_group = collections.defaultdict(list)
    for test_class, starts in context_starts.items():
        starts_of_group[group_name[test_class]] += starts
    context_start = {
        group: averaged(statistics.median(starts), planned_context_start.get(group))
        for group, starts in starts_of_group.items()
        if starts
    }
    with open("test-timings.tsv", "w") as timings:
        for test_class, recorded in sorted(seconds.items()):
            group = group_name[test_class]
            timings.write(
                f"{test_class}\t{averaged(recorded, planned_seconds.get(test_class)):.3f}"
                f"\t{group}\t{context_start.get(group, 0):.3f}\n"
            )


if __name__ == "__main__":
    main()
