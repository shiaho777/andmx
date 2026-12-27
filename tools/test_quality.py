import json
import struct
import subprocess
import tempfile
import unittest
from unittest.mock import Mock, patch
from pathlib import Path

from agent_evals import evaluate
from device_tests import check_result, run_instrumentation, test_inventory
from quality import history_metrics, lint_counts
from verify_release import NOTES, ROOT, verify_library, verify_manifest, verify_startup, versions


class QualityChecks(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        for file in ["release/versions.properties", *NOTES]:
            target = self.root / file
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes((ROOT / file).read_bytes())

    def test_version_and_code_both_increase(self):
        path = self.root / "release/versions.properties"
        initial = path.read_text()
        for line in ["1.0.0=9", "2.0.0=4", "1.0.0-preview.2=9", "2.0.0=0", "not-semver=9"]:
            path.write_text(initial + line + "\n")
            with self.subTest(line=line), self.assertRaisesRegex(ValueError, "increase|Invalid"):
                versions(self.root)

    def test_missing_or_empty_translation(self):
        latest = versions(self.root)[-1][0]
        path = self.root / NOTES[-1]
        source = path.read_text()
        for text in (source.replace(latest, "0.0.0"), f"## {latest}\n\n## " + source.split("\n## ", 1)[1]):
            path.write_text(text)
            with self.assertRaisesRegex(ValueError, "notes"):
                versions(self.root)

    def test_history_benchmark_requires_fresh_complete_metrics(self):
        report = self.root / "history.xml"
        sample = ("AndMXBenchmark p50/p95(us) history=9/12 page=2/3 rows=100000 backfillMs=112 "
                  "missScan=100/105 missIndex=3/4 hitScan=6/8 hitIndex=7/9")
        report.write_text(f"<testsuite><system-out>{sample}</system-out></testsuite>")
        self.assertEqual(history_metrics(report)["page"], {"p50Us": 2, "p95Us": 3})
        for invalid in ("", sample.replace("page=2/3", ""), sample.replace("page=2/3", "page=3/2")):
            report.write_text(f"<testsuite><system-out>{invalid}</system-out></testsuite>")
            with self.assertRaises(ValueError):
                history_metrics(report)

    def test_lint_limits_are_per_rule(self):
        report = self.root / "lint.xml"
        for issue, severity in [("NewApi", "Error"), ("NewApi", "Warning"), ("Legacy", "Fatal")]:
            report.write_text(f'<issues><issue severity="{severity}" id="{issue}"/></issues>')
            with self.assertRaises(ValueError):
                lint_counts(report, {"Legacy": 3})

    def test_agp_update_limit_only_covers_one_pinned_catalog_declaration(self):
        report = self.root / "lint.xml"
        rule = "AndroidGradlePluginVersion:com.android.application:8.5.2"
        limits = {rule: 1}
        warning = ('<issue severity="Warning" id="AndroidGradlePluginVersion" '
                   'message="A newer version of com.android.application than 8.5.2 is available: 9.5.3">'
                   '<location file="/ci/gradle/libs.versions.toml" line="2" column="7"/></issue>')
        report.write_text(f"<issues>{warning * 3}</issues>")
        self.assertEqual(lint_counts(report, limits), {rule: 1})
        for before, after in [('line="2"', 'line="3"'), ("gradle/libs.versions.toml", "build.gradle.kts"),
                              ("8.5.2", "8.5.1"), ("com.android.application", "com.android.library"),
                              ("Warning", "Error"), ("Warning", "Fatal")]:
            report.write_text(f"<issues>{warning}{warning.replace(before, after)}</issues>")
            with self.subTest(after=after), self.assertRaises(ValueError):
                lint_counts(report, limits)

    def test_online_update_limits_do_not_cover_other_pins_or_files(self):
        report = self.root / "lint.xml"
        for rule, path, name, version in (
            ("AndroidGradlePluginVersion", "gradle/wrapper/gradle-wrapper.properties", "Gradle", "8.14.3"),
            ("NewerVersionAvailable", "app/build.gradle.kts", "org.tomlj:tomlj", "1.1.1"),
            ("NewerVersionAvailable", "gradle/libs.versions.toml", "org.jetbrains.kotlin.android", "2.3.21"),
        ):
            prefix = f"{rule}:{path}" if rule == "NewerVersionAvailable" else rule
            limits = {f"{prefix}:{name}:{version}": 1}
            warning = (f'<issue severity="Warning" id="{rule}" '
                       f'message="A newer version of {name} than {version} is available: 10.0">'
                       f'<location file="/ci/{path}" line="3" column="7"/></issue>')
            report.write_text(f"<issues>{warning * 2}</issues>")
            self.assertEqual(lint_counts(report, limits), limits)
            for before, after in [(version, "0.1"), (path, "core/build.gradle.kts"), ('line="3"', 'line="4"'),
                                  (f"of {name} ", "of other "), ("Warning", "Error")]:
                report.write_text(f"<issues>{warning}{warning.replace(before, after)}</issues>")
                with self.subTest(rule=rule, after=after), self.assertRaises(ValueError):
                    lint_counts(report, limits)

    def test_signed_metadata_must_match_apk_and_commit(self):
        name, code = versions(self.root)[-1]
        apk = self.root / f"andmx.{name}.APK"
        digest, cert, commit = "a" * 64, "b" * 64, "c" * 40
        metadata = dict(versionName=name, versionCode=int(code), apk=apk.name, packageName="com.andmx",
                        sha256=digest, sourceCommit=commit, certificateSha256=cert, workingTreeDirty=True)
        path = self.root / "release-manifest.json"
        (self.root / "SHA256SUMS").write_text(f"{digest}  {apk.name}\n")
        with patch("verify_release.signer", return_value=cert), patch("subprocess.check_output", return_value=commit):
            path.write_text(json.dumps(metadata))
            verify_manifest(apk, self.root, name, code, digest, cert, None)
            for field in ("apk", "versionCode", "certificateSha256", "sourceCommit", "sha256"):
                path.write_text(json.dumps({**metadata, field: "incorrect"}))
                with self.subTest(field=field), self.assertRaises(ValueError):
                    verify_manifest(apk, self.root, name, code, digest, cert, None)

    def test_release_excludes_only_downloadable_emoji_startup(self):
        lifecycle = "androidx.lifecycle.ProcessLifecycleInitializer"
        profile = "androidx.profileinstaller.ProfileInstallerInitializer"
        manifest = f"{lifecycle}\n{profile}"
        verify_startup(manifest)
        with self.assertRaisesRegex(ValueError, "external provider"):
            verify_startup(manifest + "\nandroidx.emoji2.text.EmojiCompatInitializer")
        for missing in (lifecycle, profile):
            with self.subTest(missing=missing), self.assertRaisesRegex(ValueError, "Missing startup"):
                verify_startup(manifest.replace(missing, ""))

    def test_release_requires_16k_load_segments(self):
        elf = bytearray(120)
        elf[:6] = b"\x7fELF\x02\x01"
        struct.pack_into("<H", elf, 18, 183)
        struct.pack_into("<Q", elf, 32, 64)
        struct.pack_into("<HH", elf, 54, 56, 1)
        struct.pack_into("<I", elf, 64, 1)
        name = "lib/arm64-v8a/test.so"
        struct.pack_into("<Q", elf, 112, 16384)
        verify_library(name, elf)
        struct.pack_into("<Q", elf, 112, 4096)
        with self.assertRaisesRegex(ValueError, "alignment"):
            verify_library(name, elf)

    def test_agent_evals_require_real_passes(self):
        task = dict(id="test", fixture="file", task="edit", accept="saved", checks=["Agent.edit"])
        xml = self.root / "TEST-Agent.xml"
        for body in ("<skipped/>", "<failure/>", "<error/>", ""):
            xml.write_text(f'<testsuite><testcase classname="com.andmx.Agent" name="edit" time="0.1">{body}</testcase></testsuite>')
            self.assertEqual(evaluate([task], [xml])["passed"], int(not body))
        self.assertEqual(evaluate([task], [])["passed"], 0)

    def test_device_results_are_complete(self):
        self.assertTrue(all(test_inventory().values()))
        output = "INSTRUMENTATION_STATUS_CODE: 1\nINSTRUMENTATION_STATUS_CODE: 0\nOK (1 test)\nINSTRUMENTATION_CODE: -1"
        check_result(output, 1)
        for bad in [output.replace(": 0", ": -3"), output.replace(": 0", ": -4"),
                    output.replace("OK", "FAILURES"), output[:-1], ""]:
            with self.assertRaises(RuntimeError):
                check_result(bad, 1)
        with self.assertRaises(RuntimeError):
            check_result(output, 2)

    def test_device_disconnect_retains_the_last_test_and_fails_without_retry(self):
        partial = "INSTRUMENTATION_STATUS: test=launch\nINSTRUMENTATION_STATUS_CODE: 1"
        for failure in (subprocess.CalledProcessError(255, "adb", output=partial),
                        subprocess.TimeoutExpired("adb", 900, output=partial.encode())):
            adb = Mock(side_effect=[failure, OSError(), OSError(), OSError(), OSError()])
            with patch("builtins.print") as log, self.assertRaises(type(failure)) as raised:
                run_instrumentation(adb, "com.andmx.SmokeTest", 1, [], True)
            self.assertIs(raised.exception, failure)
            self.assertEqual(1, sum("instrument" in call.args for call in adb.call_args_list))
            log.assert_any_call(partial, flush=True)

    def test_crash_preserves_evidence_and_fails_without_retry(self):
        crash = "INSTRUMENTATION_RESULT: shortMsg=Process crashed.\nINSTRUMENTATION_CODE: 0"
        adb = Mock(side_effect=[crash, "native stack", "renderer exit", "exit reason", "WebView version"])
        with patch("builtins.print") as log, self.assertRaisesRegex(RuntimeError, "Expected 1"):
            run_instrumentation(adb, "com.andmx.DynamicWorkflowRunnerTest", 1, [], True)
        self.assertEqual(1, sum("instrument" in call.args for call in adb.call_args_list))
        for message in [crash, "native stack", "renderer exit", "exit reason", "WebView version"]:
            log.assert_any_call(message, flush=True)
        adb = Mock(side_effect=[crash, OSError(), OSError(), OSError(), OSError()])
        with patch("builtins.print"), self.assertRaisesRegex(RuntimeError, "Expected 1"):
            run_instrumentation(adb, "com.andmx.DynamicWorkflowRunnerTest", 1, [], True)


if __name__ == "__main__":
    unittest.main()
