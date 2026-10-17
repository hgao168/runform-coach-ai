from app import analyzer
from app.analyzer import _cadence_from_strikes


def _frames():
    return [(round(i * 0.1, 2), "jpeg") for i in range(30)]


def test_cadence_is_derived_from_observed_strike_times_not_form_score():
    data = {"foot_strike_times_seconds": [0.4, 0.7, 1.0, 1.3, 1.6]}
    assert _cadence_from_strikes(data, _frames()) == 200


def test_cadence_missing_when_strikes_or_frame_density_insufficient():
    frames = _frames()
    assert _cadence_from_strikes({"foot_strike_times_seconds": []}, frames) is None
    assert _cadence_from_strikes({"foot_strike_times_seconds": [0.4, 0.7, 1.0]}, frames) is None
    assert (
        _cadence_from_strikes({"foot_strike_times_seconds": [0.4, 0.7, 1.0, 1.3]}, frames[:10])
        is None
    )
    sparse = [(i * 0.25, "jpeg") for i in range(30)]
    assert (
        _cadence_from_strikes({"foot_strike_times_seconds": [0.5, 0.75, 1.0, 1.25]}, sparse) is None
    )


def test_cadence_rejects_unsampled_or_implausible_strikes():
    frames = _frames()
    assert (
        _cadence_from_strikes({"foot_strike_times_seconds": [0.4, 0.73, 1.0, 1.3]}, frames) is None
    )
    assert (
        _cadence_from_strikes({"foot_strike_times_seconds": [0.2, 0.3, 0.4, 0.5]}, frames) is None
    )
    assert (
        _cadence_from_strikes({"foot_strike_times_seconds": [0.4, 0.7, 1.0, 3.0]}, frames) is None
    )


def test_video_response_exposes_only_server_derived_cadence(monkeypatch):
    monkeypatch.setenv("OPENAI_API_KEY", "test-only")
    monkeypatch.setattr(analyzer, "_extract_frames", lambda *_args, **_kwargs: _frames())
    monkeypatch.setattr(analyzer, "OpenAI", lambda **_kwargs: object())
    monkeypatch.setattr(
        analyzer,
        "_request_video_analysis",
        lambda *_args: {
            "summary": "ok",
            "video_quality_score": 0.9,
            "foot_strike_times_seconds": [0.4, 0.7, 1.0, 1.3],
            "metrics": [
                {
                    "name": "Cadence",
                    "score": 0.6,
                    "status": "Moderate",
                    "explanation": "Quick steps",
                    "estimated_value": 999,
                    "unit": "spm",
                },
                {
                    "name": "Trunk lean",
                    "score": 0.7,
                    "status": "Good",
                    "explanation": "Lean looks good",
                    "estimated_value": 45,
                    "unit": "°",
                },
            ],
            "issues": [],
        },
    )

    result = analyzer.analyze_running_video(b"fake", "test.mp4")

    assert result.metrics[0].estimated_value == 200
    assert result.metrics[0].unit == "spm"
    assert result.metrics[1].estimated_value is None
    assert result.metrics[1].unit is None
    assert result.metrics[0].score == 0.6
