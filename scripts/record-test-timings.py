#!/usr/bin/env python3
"""Record what the next run's test shard plan needs: each test class's seconds and its Spring context group.

Reads the merged results of every test JVM (build/test-results/*/*.xml), the timings this run was planned
with (planned-timings/test-timings.tsv), and the groups the springContextGroups task found
(build/metrics/spring-context-groups.tsv: a test class and the number of a group of classes whose
Spring context configurations are equal, so Spring runs them all on one cached context). Writes
test-timings.tsv with three columns: the class, its seconds averaged with the planned ones, and
its group, named after the group's first class.

A top-level class whose nested classes sit in different groups joins those groups into one, since
the planner must keep all of them with it.
"""

import collections
import glob
import pathlib
import xml.etree.ElementTree as ET


def class_seconds():
    seconds = collections.Counter()
    for result in glob.glob("build/test-results/*/*.xml"):
        suite = ET.parse(result).getroot()
        seconds[suite.get("name").split("$")[0].replace(".", "/")] += float(suite.get("time", 0))
    return seconds


def planned_seconds():
    return {
        columns[0]: float(columns[1])
        for columns in (
            line.split("\t")
            for line in pathlib.Path("planned-timings/test-timings.tsv").read_text().splitlines()
            if line
        )
    }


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


def main():
    seconds = class_seconds()
    planned = planned_seconds()
    groups = spring_context_groups()
    members = collections.defaultdict(list)
    for test_class in seconds:
        members[groups.find(test_class)].append(test_class)
    group_name = {test_class: min(group) for group in members.values() for test_class in group}
    with open("test-timings.tsv", "w") as timings:
        for test_class, total in sorted(seconds.items()):
            averaged = (total + planned[test_class]) / 2 if test_class in planned else total
            timings.write(f"{test_class}\t{averaged:.3f}\t{group_name[test_class]}\n")


if __name__ == "__main__":
    main()
