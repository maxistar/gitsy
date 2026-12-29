import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).parent))
import release_tool as tool


class ReleaseToolTest(unittest.TestCase):
    def test_metadata_exposes_alpha_play_track(self):
        self.assertEqual(tool.metadata()["playTrack"], "alpha")

    def test_fastlane_upload_lane_has_required_inputs(self):
        fastfile = (tool.ROOT / "fastlane" / "Fastfile").read_text(encoding="utf-8")
        for value in ("upload_release", "me.maxistar.gitsy", "version_code", "metadata_path", "skip_upload_apk: true", "skip_upload_images: true", "skip_upload_screenshots: true"):
            self.assertIn(value, fastfile)

    def test_parse_groovy_version(self):
        value = tool.parse_version('versionCode 7\nversionName "1.2.3"\n')
        self.assertEqual(value, tool.Version("1.2.3", 7))

    def test_parse_requires_one_semver_version(self):
        with self.assertRaises(tool.ReleaseError):
            tool.parse_version('versionCode 1\nversionName "1.0"\n')
        with self.assertRaises(tool.ReleaseError):
            tool.parse_version('versionCode 1\nversionCode 2\nversionName "1.0.0"\n')

    def test_changelog_validation_rejects_placeholder_then_accepts_notes(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            cfg = {"metadataRoot": "metadata", "requiredLocales": ["en-US", "ru-RU"], "placeholderMarkers": ["TODO"]}
            value = tool.Version("1.0.0", 1)
            with patch.object(tool, "ROOT", root):
                for path in tool.notes(value, cfg).values():
                    path.parent.mkdir(parents=True, exist_ok=True)
                    path.write_text("TODO", encoding="utf-8")
                with self.assertRaises(tool.ReleaseError):
                    tool.validate_notes(value, cfg)
                for path in tool.notes(value, cfg).values():
                    path.write_text("Notes", encoding="utf-8")
                tool.validate_notes(value, cfg)

    @patch.object(tool, "historical_versions", return_value=[tool.Version("0.9.0", 4)])
    @patch.object(tool, "ref_exists", return_value=False)
    def test_version_code_must_increase(self, _exists, _history):
        with self.assertRaises(tool.ReleaseError):
            tool.validate_history(tool.Version("1.0.0", 4), {"tagPrefix": "v"}, allow_tag=False)

    def candidate_config(self):
        return {
            "tagPrefix": "v",
            "englishLocale": "en-US",
            "metadataRoot": "metadata",
            "requiredLocales": ["en-US", "ru-RU"],
            "placeholderMarkers": ["TODO"],
            "playTrack": "alpha",
        }

    @patch.object(tool, "validate_notes")
    @patch.object(tool, "historical_versions", return_value=[tool.Version("0.9.0", 4)])
    @patch.object(tool, "ref_exists", return_value=False)
    @patch.object(tool, "version", return_value=tool.Version("1.2.3", 6))
    @patch.object(tool, "run", return_value="commit")
    def test_candidate_accepts_squash_commit_without_source_branch(self, _run, _version, _exists, _history, _notes):
        result = tool.candidate("squashed-commit", self.candidate_config())
        self.assertEqual(result["status"], "candidate")
        self.assertEqual(result["tag"], "v1.2.3")
        self.assertEqual(result["commit"], "squashed-commit")

    @patch.object(tool, "version")
    @patch.object(tool, "ref_exists", return_value=True)
    @patch.object(tool, "run", return_value="commit")
    def test_candidate_is_noop_when_matching_tag_exists(self, _run, _exists, version):
        version.side_effect = lambda ref=None: tool.Version("1.2.3", 6)
        result = tool.candidate("master-head", self.candidate_config())
        self.assertEqual(result["status"], "noop")
        self.assertEqual(result["reason"], "tag-exists")

    @patch.object(tool, "version")
    @patch.object(tool, "ref_exists", return_value=True)
    @patch.object(tool, "run", return_value="commit")
    def test_candidate_rejects_conflicting_existing_tag(self, _run, _exists, version):
        version.side_effect = lambda ref=None: tool.Version("1.2.3", 7 if ref == "master-head" else 6)
        with self.assertRaisesRegex(tool.ReleaseError, "already exists"):
            tool.candidate("master-head", self.candidate_config())

    @patch.object(tool, "validate_notes", side_effect=tool.ReleaseError("missing changelog"))
    @patch.object(tool, "historical_versions", return_value=[tool.Version("0.9.0", 4)])
    @patch.object(tool, "ref_exists", return_value=False)
    @patch.object(tool, "version", return_value=tool.Version("1.2.3", 6))
    @patch.object(tool, "run", return_value="commit")
    def test_candidate_rejects_missing_notes(self, _run, _version, _exists, _history, _notes):
        with self.assertRaisesRegex(tool.ReleaseError, "missing changelog"):
            tool.candidate("master-head", self.candidate_config())

    @patch.object(tool, "run", return_value="tree")
    def test_candidate_requires_a_commit_ref(self, _run):
        with self.assertRaisesRegex(tool.ReleaseError, "must resolve to a commit"):
            tool.candidate("not-a-commit", self.candidate_config())


if __name__ == "__main__":
    unittest.main()
