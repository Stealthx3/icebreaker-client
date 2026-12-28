#!/usr/bin/env python3
"""
Groups the failures of the last test run by root cause.

usage: python3 -I scripts/desktop/test-causes.py <results dir> [max causes]
"""
import collections
import glob
import re
import sys
import xml.etree.ElementTree as ET

total = failed = 0
causes = collections.Counter()
where = collections.defaultdict(set)
for path in glob.glob(sys.argv[1] + "/*.xml"):
    for case in ET.parse(path).getroot().iter("testcase"):
        total += 1
        node = next((case.find(k) for k in ("failure", "error") if case.find(k) is not None), None)
        if node is None:
            continue
        failed += 1
        text = node.text or ""
        root = re.findall(r"^Caused by: (.*)$", text, re.M)
        line = (root[-1] if root else text.split("\n", 1)[0])[:170]
        line = re.sub(r"#\d+|@[0-9a-f]+", "", line)
        causes[line] += 1
        where[line].add(case.get("classname").rsplit(".", 1)[-1])
print(f"{total} tests, {failed} failed, {len(causes)} causes")
for line, n in causes.most_common(int(sys.argv[2]) if len(sys.argv) > 2 else 25):
    print(n, line, "|", ", ".join(sorted(where[line]))[:110])
