import unittest
from compute_version import (
    compute_next_version,
    compute_version_code,
    detect_bump_level,
    parse_semver,
)


class ComputeVersionTest(unittest.TestCase):
    def test_initial_release_starts_at_1_0_0(self):
        info = compute_next_version(
            existing_tags=[],
            existing_releases=[],
            commit_messages=["chore: init"],
        )
        self.assertEqual("1.0.0", info["version"])
        self.assertEqual("v1.0.0", info["tag"])
        self.assertEqual("initial", info["bump_level"])
        self.assertEqual(1_000_000, compute_version_code(info["tuple"]))

    def test_patch_bump_for_fix_and_regular_commits(self):
        info = compute_next_version(
            existing_tags=["v1.0.0"],
            existing_releases=["v1.0.0"],
            commit_messages=["fix: repair DNS resolver", "docs: update readme"],
        )
        self.assertEqual("1.0.1", info["version"])
        self.assertEqual("v1.0.1", info["tag"])
        self.assertEqual("patch", info["bump_level"])
        self.assertEqual(1_000_001, compute_version_code(info["tuple"]))

    def test_minor_bump_for_feat_commit(self):
        info = compute_next_version(
            existing_tags=["v1.0.1"],
            existing_releases=[],
            commit_messages=["fix: small tweak", "feat(terminal): add split tabs"],
        )
        self.assertEqual("1.1.0", info["version"])
        self.assertEqual("v1.1.0", info["tag"])
        self.assertEqual("minor", info["bump_level"])
        self.assertEqual(1_001_000, compute_version_code(info["tuple"]))

    def test_major_bump_for_breaking_change(self):
        info = compute_next_version(
            existing_tags=["v1.2.4"],
            existing_releases=["v1.2.4"],
            commit_messages=["feat!: migrate storage layout"],
        )
        self.assertEqual("2.0.0", info["version"])
        self.assertEqual("v2.0.0", info["tag"])
        self.assertEqual("major", info["bump_level"])
        self.assertEqual(2_000_000, compute_version_code(info["tuple"]))

    def test_never_reuses_existing_version_on_collision(self):
        info = compute_next_version(
            existing_tags=["v1.0.0", "v1.0.1"],
            existing_releases=["v1.0.2"],
            commit_messages=["feat: something"],
        )
        # Highest is 1.0.2 -> minor bump gives 1.1.0 (unused)
        self.assertEqual("1.1.0", info["version"])

        info_patch = compute_next_version(
            existing_tags=["v1.0.0"],
            existing_releases=["v1.0.1", "v1.0.2"],
            commit_messages=["fix: bug"],
        )
        # Highest is 1.0.2 -> patch bump gives 1.0.3 (never reuses 1.0.1 or 1.0.2)
        self.assertEqual("1.0.3", info_patch["version"])

    def test_detects_breaking_footer(self):
        level = detect_bump_level(["refactor: rewrite\n\nBREAKING CHANGE: API updated"])
        self.assertEqual("major", level)

    def test_parse_semver_rejects_invalid_tags(self):
        self.assertIsNone(parse_semver("latest"))
        self.assertIsNone(parse_semver("v1.0"))
        self.assertEqual((1, 2, 3), parse_semver("v1.2.3"))

    def test_forced_tag_blocks_duplicate_release(self):
        with self.assertRaises(ValueError):
            compute_next_version(
                existing_tags=["v1.2.3"],
                existing_releases=["v1.2.3"],
                commit_messages=[],
                forced_ref_tag="1.2.3",
            )

        info = compute_next_version(
            existing_tags=["v1.2.3", "v1.2.4"],
            existing_releases=["v1.2.3"],
            commit_messages=[],
            forced_ref_tag="v1.2.4",
        )
        self.assertEqual("1.2.4", info["version"])
        self.assertEqual("v1.2.4", info["tag"])


if __name__ == "__main__":
    unittest.main()
