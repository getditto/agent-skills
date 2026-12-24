import importlib.util
import io
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import MagicMock, patch

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))
SPEC = importlib.util.spec_from_file_location("age", ROOT / "scripts/check-dependency-age.py")
AGE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(AGE)


class DependencyAgeTests(unittest.TestCase):
    cutoff = AGE.timestamp("2026-10-31T17:09:20Z")

    def test_exact_boundary_is_allowed(self):
        AGE.require_mature("release", self.cutoff, self.cutoff)

    def test_one_microsecond_too_young_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "after"):
            AGE.require_mature("release", AGE.timestamp("2026-10-31T17:09:20.000001Z"), self.cutoff)

    def test_timezones_are_normalized(self):
        self.assertEqual(self.cutoff, AGE.timestamp("2026-10-31T12:09:20-05:00"))
        with self.assertRaises(ValueError):
            AGE.timestamp("2026-10-31T17:09:20")

    def test_old_release_with_retargeted_recent_commit_is_rejected(self):
        sha = "a" * 40
        data = [
            {"draft": False, "prerelease": False, "published_at": "2026-10-01T00:00:00Z"},
            {"object": {"type": "commit", "sha": sha}},
            {"commit": {"committer": {"date": "2026-11-03T00:00:00Z"}}},
        ]
        with patch.object(AGE, "fetch_json", side_effect=data), self.assertRaisesRegex(ValueError, "after"):
            AGE.action_check("actions/example", sha, "v1.0.0", self.cutoff)

    def test_commit_must_match_exact_release(self):
        data = [
            {"draft": False, "prerelease": False, "published_at": "2026-10-01T00:00:00Z"},
            {"object": {"type": "commit", "sha": "b" * 40}},
        ]
        with patch.object(AGE, "fetch_json", side_effect=data), self.assertRaisesRegex(ValueError, "does not match"):
            AGE.action_check("actions/example", "a" * 40, "v1.0.0", self.cutoff)

    def test_floating_action_tag_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            path = root / ".github/workflows/example.yml"
            path.parent.mkdir(parents=True)
            path.write_text("steps:\n  - uses: actions/checkout@v7\n")
            with patch.object(AGE.subprocess, "check_output", return_value=b".github/workflows/example.yml\0"):
                with self.assertRaisesRegex(ValueError, "full SHA"):
                    AGE.collect(root, self.cutoff)

    def test_npm_artifact_must_match_registry_release(self):
        url = "https://registry.npmjs.org/example/-/example-1.0.0.tgz"
        metadata = {"time": {"1.0.0": "2026-10-01T00:00:00Z"},
                    "versions": {"1.0.0": {"dist": {"tarball": url, "integrity": "sha512-reviewed"}}}}
        with patch.object(AGE, "fetch_json", return_value=metadata):
            AGE.npm_check("example", {"1.0.0": {(url, "sha512-reviewed")}}, self.cutoff)
            for artifact in ((url + "-young", "sha512-reviewed"), (url, "sha512-other")):
                with self.subTest(artifact=artifact), self.assertRaisesRegex(ValueError, "differs"):
                    AGE.npm_check("example", {"1.0.0": {artifact}}, self.cutoff)

    def test_new_ditto_npm_release_bypasses_age_but_not_integrity(self):
        url = "https://registry.npmjs.org/@dittolive/ditto/-/ditto-5.3.0.tgz"
        metadata = {"time": {"5.3.0": "2026-12-11T04:56:51Z"},
                    "versions": {"5.3.0": {"dist": {"tarball": url, "integrity": "sha512-reviewed"}}}}
        with patch.object(AGE, "fetch_json", return_value=metadata):
            AGE.npm_check("@dittolive/ditto", {"5.3.0": {(url, "sha512-reviewed")}}, self.cutoff)
            with self.assertRaisesRegex(ValueError, "differs"):
                AGE.npm_check("@dittolive/ditto", {"5.3.0": {(url, "sha512-other")}}, self.cutoff)

    def test_new_ditto_maven_release_bypasses_age(self):
        response = MagicMock()
        response.__enter__.return_value.headers = {"Last-Modified": "Fri, 11 Dec 2026 04:35:16 GMT"}
        for group in ("com.ditto", "live.ditto"):
            with self.subTest(group=group), patch.object(AGE, "request", return_value=response):
                AGE.maven_check(group, "ditto", "5.3.0", self.cutoff)
        with patch.object(AGE, "request", return_value=response), self.assertRaisesRegex(ValueError, "after"):
            AGE.maven_check("com.example", "library", "1.0.0", self.cutoff)

    def test_npm_alias_is_rejected(self):
        import json
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "package-lock.json").write_text(json.dumps({"packages": {
                "node_modules/alias": {"name": "actual", "version": "1.0.0",
                    "resolved": "https://registry.npmjs.org/actual/-/actual-1.0.0.tgz", "integrity": "sha512-test"}}}))
            with patch.object(AGE.subprocess, "check_output", return_value=b"package-lock.json\0"):
                with self.assertRaisesRegex(ValueError, "aliases"):
                    AGE.collect(root, self.cutoff)

    def test_maven_versions_with_two_or_four_parts_and_jre_suffix_are_checked(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            path = root / "build.gradle.kts"
            path.write_text('classpath("a:b:1.86")\nclasspath("a:c:2.0.6.1")\nclasspath("a:d:33.7.2-jre")')
            with patch.object(AGE.subprocess, "check_output", return_value=b"build.gradle.kts\0"):
                _, _, modules = AGE.collect(root, self.cutoff)
            self.assertEqual(modules, {("a", "b", "1.86"), ("a", "c", "2.0.6.1"), ("a", "d", "33.7.2-jre")})

    def test_spring_boot_gradle_plugins_are_extracted(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            path = root / "tests/java-sdk/minimal-app/build.gradle.kts"
            path.parent.mkdir(parents=True)
            path.write_text(
                'plugins {\n'
                '    id("org.springframework.boot") version "4.2.1"\n'
                '    id("io.spring.dependency-management") version "1.1.7"\n'
                '}\n'
            )
            with patch.object(AGE.subprocess, "check_output",
                              return_value=b"tests/java-sdk/minimal-app/build.gradle.kts\0"):
                _, _, modules = AGE.collect(root, self.cutoff)
            self.assertEqual(modules, {
                ("org.springframework.boot", "spring-boot-gradle-plugin", "4.2.1"),
                ("io.spring.gradle", "dependency-management-plugin", "1.1.7"),
            })

    def test_wrapper_jar_must_match_official_checksum(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            properties = root / "gradle-wrapper.properties"
            properties.write_text("distributionUrl=https://services.gradle.org/distributions/gradle-9.8.2-bin.zip\ndistributionSha256Sum=expected\n")
            (root / "gradle-wrapper.jar").write_bytes(b"unexpected wrapper")
            release = [{"version": "9.8.2", "buildTime": "20261019162926+0000"}]
            with patch.object(AGE, "fetch_json", return_value=release):
                with patch.object(AGE, "request", side_effect=[io.BytesIO(b"expected"), io.BytesIO(b"0" * 64)]):
                    with self.assertRaisesRegex(ValueError, "wrapper JAR differs"):
                        AGE.gradle_check(properties, self.cutoff)

    LOCK = """packages:
  provider:
    dependency: "direct main"
    description:
      name: provider
      sha256: "abc123"
      url: "https://pub.dev"
    source: hosted
    version: "6.1.5"
  ditto_live:
    dependency: "direct main"
    description:
      name: ditto_live
      sha256: "def456"
      url: "https://pub.dev"
    source: hosted
    version: "5.2.0"
  flutter:
    dependency: "direct main"
    description: flutter
    source: sdk
    version: "0.0.0"
"""

    def pub_stub(self, published="2026-10-01T00:00:00Z", sha="abc123",
                 ditto_published="2026-10-01T00:00:00Z"):
        url = "https://pub.dev/api/packages/provider/versions/6.1.5"
        ditto = "https://pub.dev/api/packages/ditto_live/versions/5.2.0"

        def respond(requested):
            if requested == url:
                return {"published": published, "archive_sha256": sha}
            if requested == ditto:
                return {"published": ditto_published, "archive_sha256": "def456"}
            return self.fail(requested)
        return respond

    def write_lock(self, directory, text=None):
        path = Path(directory) / "pubspec.lock"
        path.write_text(self.LOCK if text is None else text)
        return path

    def test_pub_ok_passes(self):
        with tempfile.TemporaryDirectory() as directory:
            with patch.object(AGE, "fetch_json", side_effect=self.pub_stub()):
                AGE.pub_check(self.write_lock(directory), self.cutoff)

    def test_new_ditto_pub_release_bypasses_age(self):
        with tempfile.TemporaryDirectory() as directory:
            with patch.object(AGE, "fetch_json",
                              side_effect=self.pub_stub(ditto_published="2026-12-11T04:56:51Z")):
                AGE.pub_check(self.write_lock(directory), self.cutoff)

    def test_pub_too_new_flagged(self):
        with tempfile.TemporaryDirectory() as directory:
            with patch.object(AGE, "fetch_json", side_effect=self.pub_stub(published="2026-11-03T00:00:00Z")):
                with self.assertRaisesRegex(ValueError, "pub provider@6.1.5.*after"):
                    AGE.pub_check(self.write_lock(directory), self.cutoff)

    def test_pub_sha_mismatch_flagged(self):
        with tempfile.TemporaryDirectory() as directory:
            with patch.object(AGE, "fetch_json", side_effect=self.pub_stub(sha="other")):
                with self.assertRaisesRegex(ValueError, "sha256 differs"):
                    AGE.pub_check(self.write_lock(directory), self.cutoff)

    def test_pub_unexpected_registry_flagged(self):
        with tempfile.TemporaryDirectory() as directory:
            lock = self.write_lock(directory, self.LOCK.replace("https://pub.dev", "https://pub.example.com"))
            with patch.object(AGE, "fetch_json", side_effect=AssertionError("no network for bad source")):
                with self.assertRaisesRegex(ValueError, "unsupported source"):
                    AGE.pub_check(lock, self.cutoff)

    def test_pub_lock_without_hosted_packages_flagged(self):
        with tempfile.TemporaryDirectory() as directory:
            lock = self.write_lock(directory, "packages:\n  flutter:\n    dependency: \"direct main\"\n"
                                              "    description: flutter\n    source: sdk\n    version: \"0.0.0\"\n")
            with patch.object(AGE, "fetch_json", side_effect=AssertionError("nothing to fetch")):
                with self.assertRaisesRegex(ValueError, "no hosted pub packages"):
                    AGE.pub_check(lock, self.cutoff)

    def test_pub_lock_without_ditto_live_flagged(self):
        with tempfile.TemporaryDirectory() as directory:
            text = self.LOCK.split("  ditto_live:")[0] + "  flutter:" + self.LOCK.split("  flutter:")[1]
            lock = self.write_lock(directory, text)
            with patch.object(AGE, "fetch_json", side_effect=self.pub_stub()):
                with self.assertRaisesRegex(ValueError, "ditto_live is missing"):
                    AGE.pub_check(lock, self.cutoff)

    def test_pub_missing_sha256_flagged(self):
        with tempfile.TemporaryDirectory() as directory:
            lock = self.write_lock(directory, self.LOCK.replace('      sha256: "abc123"\n', ""))
            with patch.object(AGE, "fetch_json", return_value={"published": "2026-10-01T00:00:00Z"}):
                with self.assertRaisesRegex(ValueError, "missing sha256"):
                    AGE.pub_check(lock, self.cutoff)

    def test_untracked_pub_lockfile_is_ignored(self):
        listed = b"tests/flutter-sdk/app/pubspec.lock\0tests/flutter-sdk/app/pubspec.yaml\0other/pubspec.lock\0"
        with patch.object(AGE.subprocess, "check_output", return_value=listed):
            found = AGE.pub_lockfiles(Path("/repo"))
        self.assertEqual(found, [Path("/repo/tests/flutter-sdk/app/pubspec.lock")])

    def test_flutter_pin_too_new_flagged(self):
        releases = {"releases": [
            {"version": "3.50.0", "channel": "beta", "release_date": "2026-10-01T00:00:00Z"},
            {"version": "3.50.0", "channel": "stable", "release_date": "2026-11-03T00:00:00Z"}]}
        with tempfile.TemporaryDirectory() as directory:
            pin = Path(directory) / "versions.json"
            pin.write_text('{"flutter": "3.50.0"}')
            with patch.object(AGE, "fetch_json", return_value=releases):
                with self.assertRaisesRegex(ValueError, "Flutter 3.50.0.*after"):
                    AGE.flutter_check(pin, self.cutoff)
                pin.write_text('{"flutter": "9.9.9"}')
                with self.assertRaisesRegex(ValueError, "no stable release"):
                    AGE.flutter_check(pin, self.cutoff)

    def test_flutter_pin_old_stable_passes(self):
        releases = {"releases": [{"version": "3.50.0", "channel": "stable", "release_date": "2026-10-01T00:00:00Z"}]}
        with tempfile.TemporaryDirectory() as directory:
            pin = Path(directory) / "versions.json"
            pin.write_text('{"flutter": "3.50.0"}')
            with patch.object(AGE, "fetch_json", return_value=releases):
                AGE.flutter_check(pin, self.cutoff)


if __name__ == "__main__":
    unittest.main()
