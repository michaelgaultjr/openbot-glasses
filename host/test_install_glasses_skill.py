from pathlib import Path
import tempfile
import unittest
from install_glasses_skill import install


class SkillInstallerTest(unittest.TestCase):
    def test_installs_real_skill_and_preserves_user_edits(self):
        source = Path(__file__).resolve().parent.parent / "skills/glasses/SKILL.md"
        with tempfile.TemporaryDirectory() as directory:
            target = Path(directory) / ".agents/skills/glasses/SKILL.md"
            self.assertTrue(install(source, target))
            self.assertEqual(source.read_bytes(), target.read_bytes())
            target.write_text("User's refined skill")
            self.assertFalse(install(source, target))
            self.assertEqual("User's refined skill", target.read_text())


if __name__ == "__main__":
    unittest.main()
