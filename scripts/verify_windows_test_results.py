"""Require the Windows DPAPI integration test to execute and pass."""

import argparse
from pathlib import Path
import sys
import xml.etree.ElementTree as ET


TEST_CLASS = "com.metrolist.shared.settings.CredentialPersistenceTest"
TEST_NAME = "windowsDpapiRoundTripsAllCredentialsAcrossRepeatedWrites"


def verify(directory):
    cases = [case for report in Path(directory).glob("TEST-*.xml")
             for case in ET.parse(report).iter("testcase")
             if case.get("classname") == TEST_CLASS and case.get("name") in (TEST_NAME, f"{TEST_NAME}[desktop]")]
    if len(cases) != 1:
        raise ValueError("Expected exactly one Windows DPAPI test result")
    if any(cases[0].find(status) is not None for status in ("skipped", "failure", "error")):
        raise ValueError("Windows DPAPI test did not execute successfully")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    args = parser.parse_args()
    try:
        verify(args.directory)
    except (ValueError, OSError, ET.ParseError) as error:
        print(f"::error::{error}", file=sys.stderr)
        return 1
    print("Windows DPAPI integration test passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
