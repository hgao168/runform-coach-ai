from app import analyzer
from app.analyzer import _cadence_from_strikes, _reconcile_video_cadence
from app.schemas import Metric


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
    assert result.metrics[0].score == 0.4
    assert result.metrics[0].status == "Needs work"
    # Weighted cadence (0.30) and trunk lean (0.25), then video-quality factor 0.97.
    assert result.confidence == 0.52
    assert "200 spm" in result.summary
    assert result.issues[0].title == "Cadence above target"
    assert len(result.issues[0].recommended_exercises) == 2


def test_130_spm_cannot_be_labeled_good_even_if_model_said_good():
    metric = Metric(
        name="Cadence",
        score=0.9,
        status="Good",
        explanation="Great cadence.",
    )

    _reconcile_video_cadence(metric, 130, "en")

    assert metric.estimated_value == 130
    assert metric.unit == "spm"
    assert metric.status == "Needs work"
    assert metric.score == 0.4
    assert "130 spm" in metric.explanation
    assert "below" in metric.explanation
    assert "Great cadence" not in metric.explanation


def test_in_range_estimate_is_consistently_good_and_localized():
    metric = Metric(name="Cadence", score=0.3, status="Needs work", explanation="slow")

    _reconcile_video_cadence(metric, 170, "zh-Hans")

    assert metric.estimated_value == 170
    assert metric.status == "Good"
    assert metric.score == 0.85
    assert "170" in metric.explanation
    assert "目标范围" in metric.explanation


def test_video_without_strike_evidence_preserves_qualitative_cadence(monkeypatch):
    monkeypatch.setenv("OPENAI_API_KEY", "test-only")
    monkeypatch.setattr(analyzer, "_extract_frames", lambda *_args, **_kwargs: _frames())
    monkeypatch.setattr(analyzer, "OpenAI", lambda **_kwargs: object())
    monkeypatch.setattr(
        analyzer,
        "_request_video_analysis",
        lambda *_args: {
            "summary": "ok",
            "foot_strike_times_seconds": [],
            "metrics": [
                {
                    "name": "Cadence",
                    "score": 0.7,
                    "status": "Moderate",
                    "explanation": "Visible steps appear steady.",
                }
            ],
            "issues": [],
        },
    )

    result = analyzer.analyze_running_video(b"fake", "test.mp4")

    assert result.metrics[0].estimated_value is None
    assert result.metrics[0].score == 0.7
    assert result.metrics[0].status == "Moderate"
    assert result.metrics[0].explanation == "Visible steps appear steady."
    assert result.summary == "ok"
    assert result.issues == []


def test_low_estimate_replaces_contradictory_summary_and_cadence_issue(monkeypatch):
    monkeypatch.setenv("OPENAI_API_KEY", "test-only")
    monkeypatch.setattr(analyzer, "_extract_frames", lambda *_args, **_kwargs: _frames())
    monkeypatch.setattr(analyzer, "_cadence_from_strikes", lambda *_args: 130)
    monkeypatch.setattr(analyzer, "OpenAI", lambda **_kwargs: object())
    monkeypatch.setattr(
        analyzer,
        "_request_video_analysis",
        lambda *_args: {
            "summary": "Great cadence within target.",
            "foot_strike_times_seconds": [0.4, 0.7, 1.0, 1.3],
            "metrics": [
                {
                    "name": "Cadence",
                    "score": 0.9,
                    "status": "Good",
                    "explanation": "Great cadence.",
                }
            ],
            "issues": [
                {
                    "title": "Cadence is great",
                    "severity": "Low",
                    "explanation": "Keep this great cadence.",
                    "recommended_exercises": [],
                },
                {
                    "title": "Vertical oscillation",
                    "severity": "Medium",
                    "explanation": "Some bouncing.",
                    "recommended_exercises": [],
                },
            ],
        },
    )

    result = analyzer.analyze_running_video(b"fake", "test.mp4")

    assert result.metrics[0].estimated_value == 130
    assert result.metrics[0].score == 0.4
    assert result.metrics[0].status == "Needs work"
    assert result.confidence == 0.36
    assert "130 spm" in result.summary
    assert "below" in result.summary
    assert "Great cadence" not in result.summary
    assert [issue.title for issue in result.issues] == [
        "Cadence below target",
        "Vertical oscillation",
    ]
    assert len(result.issues[0].recommended_exercises) == 2
    assert result.issues[0].severity == "High"
    assert all("great cadence" not in issue.explanation.lower() for issue in result.issues)
