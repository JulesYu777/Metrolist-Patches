"""Windows release checks must represent executed tests and a launched ZIP."""

from pathlib import Path
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))
import verify_windows_test_results as results


class WindowsVerificationTest(unittest.TestCase):
    def test_dpapi_result_must_exist_and_pass_without_skipping(self):
        with tempfile.TemporaryDirectory() as directory:
            report = Path(directory) / "TEST-credentials.xml"
            with self.assertRaisesRegex(ValueError, "exactly one"):
                results.verify(directory)
            for name in (results.TEST_NAME, f"{results.TEST_NAME}[desktop]"):
                for status in ("", "<skipped/>", "<failure/>", "<error/>"):
                    with self.subTest(name=name, status=status):
                        report.write_text(
                            f'<testsuite><testcase classname="{results.TEST_CLASS}" '
                            f'name="{name}">{status}</testcase></testsuite>',
                            encoding="utf-8",
                        )
                        if status:
                            with self.assertRaisesRegex(ValueError, "did not execute successfully"):
                                results.verify(directory)
                        else:
                            results.verify(directory)

    def test_other_kotlin_target_does_not_count_as_windows_evidence(self):
        with tempfile.TemporaryDirectory() as directory:
            report = Path(directory) / "TEST-credentials.xml"
            report.write_text(
                f'<testsuite><testcase classname="{results.TEST_CLASS}" '
                f'name="{results.TEST_NAME}[android]"/></testsuite>',
                encoding="utf-8",
            )
            with self.assertRaisesRegex(ValueError, "exactly one"):
                results.verify(directory)

    def test_unrelated_or_duplicate_results_do_not_count_as_dpapi_evidence(self):
        with tempfile.TemporaryDirectory() as directory:
            report = Path(directory) / "TEST-credentials.xml"
            for cases in ('<testcase classname="Other" name="other"/>',
                          f'<testcase classname="{results.TEST_CLASS}" name="{results.TEST_NAME}"/>' * 2):
                with self.subTest(cases=cases):
                    report.write_text(f'<testsuite>{cases}</testsuite>', encoding="utf-8")
                    with self.assertRaisesRegex(ValueError, "exactly one"):
                        results.verify(directory)

    def test_backend_workflow_is_available_without_organization_secrets(self):
        workflow = (ROOT / ".github/workflows/verify-windows.yml").read_text()
        self.assertIn("runs-on: windows-latest", workflow)
        self.assertNotIn("secrets.", workflow)
        self.assertNotIn("blacksmith", workflow)
        for task in (":shared:desktopTest", ":desktopApp:jvmTest"):
            self.assertIn(task, workflow)
        self.assertIn("'-Pmetrolist.sourceRevision='", workflow)
        self.assertIn("python scripts/verify_windows_test_results.py shared/build/test-results/desktopTest", workflow)
        self.assertIn("persist-configuration-cache: 'false'", workflow)

    def test_release_cannot_skip_gate_or_final_zip_launch(self):
        release = (ROOT / ".github/workflows/release.yml").read_text()
        gate = release.split("- name: Require prior verification\n", 1)[1].split("  android:", 1)[0]
        self.assertNotIn("if:", gate)
        self.assertIn("release_verification.py", gate)
        workflow = (ROOT / ".github/workflows/reusable-desktop-windows.yml").read_text()
        launch = workflow.split("- name: Smoke test Windows portable package\n", 1)[1].split("- name:", 1)[0]
        self.assertNotIn("if:", launch)
        self.assertIn("scripts/desktop_smoke.py", launch)
        self.assertIn('"$env:PACKAGE_ZIP"', launch)
        self.assertIn("runner: windows-latest", workflow)

    def test_forks_do_not_automatically_allocate_upstream_runners(self):
        workflows = ROOT / ".github/workflows"
        for name, job in (("ci.yml", "changes"), ("nightly.yml", "version")):
            text = (workflows / name).read_text()
            entry = text.split(f"  {job}:\n", 1)[1].split("    runs-on:", 1)[0]
            self.assertIn("github.repository == 'MetrolistGroup/Metrolist' || github.event_name == 'workflow_dispatch'", entry)
        for name, job in (("release.yml", "prepare"), ("reporter-labels.yml", "label")):
            text = (workflows / name).read_text()
            entry = text.split(f"  {job}:\n", 1)[1].split("    runs-on:", 1)[0]
            self.assertIn("github.repository == 'MetrolistGroup/Metrolist'", entry)
        verification = (workflows / "verify-windows.yml").read_text()
        self.assertNotIn("github.repository ==", verification)
        for name in ("build-android.yml", "build-desktop.yml", "build-desktop-native.yml", "build-ios.yml"):
            text = (workflows / name).read_text()
            self.assertIn("  workflow_dispatch:", text)
            self.assertNotIn("github.repository ==", text)


if __name__ == "__main__":
    unittest.main()
