"""Keep iOS Debug traffic isolated from the production backend."""

from pathlib import Path
import re

import pytest


ROOT = Path(__file__).resolve().parents[2]
STAGING = "https://runform-coach-ai-staging.up.railway.app"
PRODUCTION = "https://runform-coach-ai-production.up.railway.app"


def _target_urls(spec: Path, configuration: str) -> dict[str, str]:
    source = spec.read_text(encoding="utf-8")
    target = source.split("\n  RunFormCoachAI:\n", 1)[1].split("\n  RunFormCoachAITests:", 1)[0]
    configs = target.split("\n      configs:\n", 1)[1].split("\n    dependencies:", 1)[0]
    section = configs.split(f"        {configuration}:\n", 1)[1]
    if configuration == "Debug":
        section = section.split("\n        Release:\n", 1)[0]
    else:
        section = section.split("\n    dependencies:", 1)[0]
    return {
        key: re.search(rf"(?m)^          {key}:\s*[\"']?([^\s\"']+)", section).group(1)
        for key in ("BACKEND_BASE_URL", "STRAVA_BACKEND_BASE_URL")
    }


@pytest.mark.parametrize("spec", [ROOT / "project.yml", ROOT / "ios" / "project.yml"])
def test_ios_debug_stays_on_staging_and_release_stays_on_production(spec: Path):
    assert _target_urls(spec, "Debug") == {
        "BACKEND_BASE_URL": STAGING,
        "STRAVA_BACKEND_BASE_URL": STAGING,
    }
    assert _target_urls(spec, "Release") == {
        "BACKEND_BASE_URL": PRODUCTION,
        "STRAVA_BACKEND_BASE_URL": PRODUCTION,
    }
