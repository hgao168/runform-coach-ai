import base64
import json
import logging
import os
import statistics
import tempfile
from pathlib import Path
from typing import Optional

import cv2
from openai import OpenAI

from .planner import generate_training_plan
from .schemas import AnalyzeProfileContext, AnalysisResponse, Exercise, Issue, Metric, PoseMetricsInput, TrainingPlanInput, TrainingPlanResponse

logger = logging.getLogger(__name__)


def _parse_llm_json(raw: str | None, context: str) -> dict:
    """Parse JSON returned by the LLM; log the malformed payload on failure."""
    if not raw:
        logger.error("%s: LLM returned empty content.", context)
        raise RuntimeError(f"{context}: LLM returned no content.")
    try:
        return json.loads(raw)
    except json.JSONDecodeError as exc:
        # Truncate to keep logs manageable while still being useful for debugging.
        snippet = raw[:1000] + ("…" if len(raw) > 1000 else "")
        logger.error("%s: malformed JSON from LLM: %s | payload: %s", context, exc, snippet)
        raise RuntimeError(f"{context}: LLM returned invalid JSON.") from exc


def _request_video_analysis(client: OpenAI, messages: list[dict]) -> dict:
    """Request vision analysis, retrying once only for unusable model content."""
    last_error: RuntimeError | None = None
    for attempt in range(2):
        response = client.chat.completions.create(
            model="gpt-4o",
            messages=messages,
            max_tokens=4000,
            temperature=0.2,
            response_format={"type": "json_object"},
        )
        choice = response.choices[0] if response.choices else None
        raw = choice.message.content if choice else None
        try:
            return _parse_llm_json(raw, "analyze_running_video")
        except RuntimeError as exc:
            last_error = exc
            usage = getattr(response, "usage", None)
            logger.warning(
                "analyze_running_video: unusable model content; attempt=%d/2 "
                "response_id=%s model=%s finish_reason=%s total_tokens=%s retrying=%s",
                attempt + 1,
                getattr(response, "id", None),
                getattr(response, "model", None),
                getattr(choice, "finish_reason", None),
                getattr(usage, "total_tokens", None),
                attempt == 0,
            )

    raise RuntimeError(
        "analyze_running_video: vision model returned unusable content after one retry."
    ) from last_error

_SYSTEM_PROMPT = """You are an expert running coach and sports biomechanics analyst. Analyze the provided video frames of a person running and give a detailed biomechanical assessment.

You MUST evaluate ALL of the following 14 biomechanical metrics. For each metric, assign a score (0.0–1.0 where 1.0 is optimal), a status (one of: "Good", "Moderate", "Needs work", "Not measurable"), and a 1-2 sentence explanation of what you observe and how to improve:
1. Cadence — step frequency; higher cadence (160–180 spm range) reduces overstride risk and landing impact. Look for quick, compact steps.
2. Overstride risk — whether the foot lands ahead of the hip center of mass. A foot landing well in front of the body increases braking forces.
3. Trunk lean — forward body lean initiated from the ankles (not bending at the hips). Slight whole-body forward lean is optimal.
4. Knee valgus / hip stability — inward knee collapse toward the midline during stance phase. Knees should track over the toes.
5. Vertical oscillation — excessive up-down bounce of the hips/head. Aim for a quiet, gliding stride with minimal vertical displacement.
6. Shoulder elevation — hunching, raised, or tense shoulders that ride up toward the ears. Shoulders should stay low and relaxed.
7. Arm swing — amplitude and rhythm of the elbow oscillation. Arms should pump smoothly in sync with leg cadence.
8. Arm crossing (knitting) — whether arms swing across the body midline instead of front-to-back. Note dominant direction if present.
9. Backward elbow drive — how far the elbow extends behind the body during the backswing. Strong rear drive aids propulsion.
10. Elbow angle — average elbow flexion angle. Target is approximately 90°; too open or too tight reduces efficiency.
11. Shoulder-arm independence — whether the arms swing independently of torso rotation. Arms should not be locked to shoulder turn.
12. Pelvic drop / hip symmetry — left-right hip height balance during stance. Dropping on one side indicates weak glute medius.
13. Step symmetry — left-right stride length and timing balance. Asymmetry increases injury risk.
14. Head forward position — forward head posture where the chin juts ahead of the shoulders. Head should be neutral over spine.

Also compute these composite scores (0.0–1.0) to summarize groups:
- Posture score: aggregate of trunk lean, shoulder elevation, and head forward position.
- Efficiency score: aggregate of cadence, overstride risk, and vertical oscillation.
- Stability score: aggregate of knee valgus, pelvic drop, and step symmetry.
- Propulsion score: aggregate of cadence, overstride risk, and backward elbow drive.
- Arm mechanics score: aggregate of arm swing, arm crossing, elbow angle, backward elbow drive, and shoulder-arm independence.
- Symmetry score: aggregate of pelvic drop and step symmetry.
- Injury risk score: estimated injury likelihood derived from instability, asymmetry, overstride, and load-transfer patterns (higher score = higher risk, so 0.0 is safest).

Additionally assess overall video quality:
- video_quality_score (0.0–1.0): rate how suitable this video is for reliable analysis. Consider: camera angle (side view is best), lighting, resolution, whether full body is visible throughout, obstructions, motion blur, clothing that obscures joint positions.
- quality_notes (list of strings): list specific quality issues if any (e.g. "Frontal angle limits knee tracking assessment", "Low light reduces joint visibility"). Empty list if quality is excellent.

If a metric cannot be assessed due to video limitations (wrong angle, body part not visible, too blurry), set status to "Not measurable" with a moderate score (0.4–0.6) and explain why in the explanation.

The image sequence is timestamped. For cadence ONLY, report \"foot_strike_times_seconds\" as an
array of frame timestamps where you can clearly see an alternating left/right foot strike.
Report [] unless both feet remain visible and at least four distinct consecutive strikes can
be identified. Do not guess strike times from the form score or desired cadence. The server
calculates cadence from these times; do not put a numeric cadence in the explanation unless
the observed frames directly support it. Other metrics remain qualitative unless measured.

Provide 1-3 targeted issues focusing on the lowest-scoring metrics. Prioritize issues with status "Needs work" or "Moderate". Skip "Good" metrics. Each issue must have exactly 2 recommended exercises.

Return ONLY valid JSON with this exact structure:
{
  "summary": "<1-2 sentence overall assessment>",
  "video_quality_score": 0.0,
  "quality_notes": ["<note>"],
  "foot_strike_times_seconds": [],
  "metrics": [
    { "name": "Cadence", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Overstride risk", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Trunk lean", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Knee valgus / hip stability", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Vertical oscillation", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Shoulder elevation", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Arm swing", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Arm crossing (knitting)", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Backward elbow drive", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Elbow angle", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Shoulder-arm independence", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Pelvic drop / hip symmetry", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Step symmetry", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Head forward position", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Posture score", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Efficiency score", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Stability score", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Propulsion score", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Arm mechanics score", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Symmetry score", "score": 0.0, "status": "Good", "explanation": "" },
    { "name": "Injury risk score", "score": 0.0, "status": "Good", "explanation": "" }
  ],
  "issues": [
    {
      "title": "",
      "severity": "",
      "explanation": "",
      "recommended_exercises": [
        { "name": "", "category": "", "sets": 0, "reps": "", "frequency_per_week": 0, "reason": "" }
      ]
    }
  ]
}"""

_METRICS_SYSTEM_PROMPT = """You are an expert running coach and sports biomechanics analyst.
You are given biomechanical metrics extracted from on-device Apple Vision pose detection.
Return ONLY valid JSON with this exact structure: { "summary": "<1-2 sentence overall assessment referencing the numbers and video quality>", "confidence": 0.0, "issues": [ { "title": "", "severity": "", "explanation": "", "recommended_exercises": [ { "name": "", "category": "", "sets": 0, "reps": "", "frequency_per_week": 0, "reason": "" } ] } ] }
Rules:
- Only generate issues for metrics with status "Needs work" or "Moderate". Skip "Good" metrics unless all metrics are Good.
- If video_quality_score < 0.65, lower confidence and explicitly say the report is approximate.
- If runner profile context is provided (gender, shoe, leg length), use it only to personalize cueing and load advice. Do not override biomechanical evidence.
- Provide 2 recommended exercises per issue.
- Maximum 3 issues."""

_LANGUAGE_NAMES: dict[str, str] = {
    "zh-Hans": "Simplified Chinese (简体中文)",
    "zh": "Simplified Chinese (简体中文)",
    "nl": "Dutch (Nederlands)",
}


def _build_video_prompt(language: str, profile_context: Optional[AnalyzeProfileContext]) -> str:
    prompt = _SYSTEM_PROMPT
    lang_name = _LANGUAGE_NAMES.get(language)
    if lang_name:
        prompt += (
            f"\n\nIMPORTANT: Return ALL coaching text in {lang_name}. "
            "This includes summary, metric explanations, issue titles, explanations, and exercise reasons."
        )
    if profile_context:
        prompt += (
            "\n\nYou may receive runner profile context from self-reported user data. "
            "Use it only to personalize explanation and cueing, not to override visible biomechanical evidence. "
            "If profile factors are missing, proceed normally."
        )
    return prompt


def _build_profile_context_text(profile_context: Optional[AnalyzeProfileContext]) -> str:
    if not profile_context:
        return ""
    parts = []
    if profile_context.gender and profile_context.gender != "unspecified":
        parts.append(f"Gender: {profile_context.gender}")
    if profile_context.shoe_size:
        parts.append(f"Shoe size: {profile_context.shoe_size}")
    if profile_context.leg_length_cm is not None:
        parts.append(f"Leg length: {profile_context.leg_length_cm:.1f} cm")
    if profile_context.shoe_brand_model:
        parts.append(f"Shoe brand/model: {profile_context.shoe_brand_model}")
    if profile_context.weekly_mileage_km is not None:
        parts.append(f"Weekly mileage: {profile_context.weekly_mileage_km:.1f} km")
    if profile_context.running_days_per_week is not None:
        parts.append(f"Running days per week: {profile_context.running_days_per_week}")
    if profile_context.injury_note:
        parts.append(f"Injury note: {profile_context.injury_note}")

    if not parts:
        return ""
    return "\nRunner profile context (self-reported):\n- " + "\n- ".join(parts)


def _build_metrics_prompt(language: str) -> str:
    prompt = _METRICS_SYSTEM_PROMPT
    lang_name = _LANGUAGE_NAMES.get(language)
    if lang_name:
        prompt += (
            f"\n\nIMPORTANT: Return ALL coaching text in {lang_name}. "
            "This includes the summary, all issue titles, explanations, exercise names, and reasons. "
            "Keep metric names in English only."
        )
    return prompt

def _extract_frames(video_path: str, num_frames: int = 30) -> list[tuple[float, str]]:
    cap = cv2.VideoCapture(video_path)
    total = int(cap.get(cv2.CAP_PROP_FRAME_COUNT))
    fps = cap.get(cv2.CAP_PROP_FPS)
    if total <= 0 or fps <= 0:
        cap.release()
        return []
    # A contiguous centre segment preserves the temporal density needed to see
    # successive foot strikes. Uniformly sampling a long clip aliases cadence.
    window = min(total, max(num_frames, int(fps * 3.5)))
    start = (total - window) // 2
    sample_count = min(num_frames, window)
    indices = sorted({start + int(i * window / sample_count) for i in range(sample_count)})
    frames: list[tuple[float, str]] = []
    for idx in indices:
        cap.set(cv2.CAP_PROP_POS_FRAMES, idx)
        ret, frame = cap.read()
        if ret:
            encoded, buf = cv2.imencode(".jpg", frame, [cv2.IMWRITE_JPEG_QUALITY, 80])
            if encoded:
                frames.append((idx / fps, base64.b64encode(buf).decode("utf-8")))
    cap.release()
    return frames


def _cadence_from_strikes(data: dict, frames: list[tuple[float, str]]) -> float | None:
    """Conservative step-rate estimate from timestamped, visible foot strikes."""
    if len(frames) < 24:
        return None
    frame_times = [timestamp for timestamp, _ in frames]
    spacing = [b - a for a, b in zip(frame_times, frame_times[1:])]
    if not spacing or statistics.median(spacing) > 0.125:
        return None
    raw = data.get("foot_strike_times_seconds")
    if not isinstance(raw, list) or len(raw) < 4:
        return None
    try:
        strikes = [float(value) for value in raw]
    except (TypeError, ValueError):
        return None
    if any(not frame_times[0] <= strike <= frame_times[-1] for strike in strikes):
        return None
    # Strike times must align to real sampled frames, not invented sub-frame times.
    if any(
        min(abs(strike - frame_time) for frame_time in frame_times) > 0.03
        for strike in strikes
    ):
        return None
    intervals = [b - a for a, b in zip(strikes, strikes[1:])]
    if not intervals or any(interval < 0.25 or interval > 0.55 for interval in intervals):
        return None
    if max(intervals) / min(intervals) > 1.5:
        return None
    cadence = 60.0 / statistics.median(intervals)
    return round(cadence) if 120 <= cadence <= 220 else None


def _reconcile_video_cadence(metric: Metric, cadence: float, language: str) -> None:
    """Keep cadence's estimate, form score, and coaching label consistent."""
    if 160 <= cadence <= 180:
        metric.score, metric.status = 0.85, "Good"
        category = "target"
    elif 145 <= cadence <= 195:
        metric.score, metric.status = 0.65, "Moderate"
        category = "near"
    else:
        metric.score, metric.status = 0.4, "Needs work"
        category = "below" if cadence < 160 else "above"

    metric.estimated_value = cadence
    metric.unit = "spm"
    messages = {
        "en": {
            "target": "within the 160–180 spm target",
            "near": "near the 160–180 spm target",
            "below": "below the 160–180 spm target",
            "above": "above the 160–180 spm target",
        },
        "zh": {
            "target": "处于 160–180 步/分钟的目标范围",
            "near": "接近 160–180 步/分钟的目标范围",
            "below": "低于 160–180 步/分钟的目标范围",
            "above": "高于 160–180 步/分钟的目标范围",
        },
        "nl": {
            "target": "binnen het streefbereik van 160–180 stappen/min",
            "near": "dicht bij het streefbereik van 160–180 stappen/min",
            "below": "onder het streefbereik van 160–180 stappen/min",
            "above": "boven het streefbereik van 160–180 stappen/min",
        },
    }
    if language.startswith("zh"):
        metric.explanation = f"根据可见落脚动作估计，步频约为 {cadence:.0f} 步/分钟，{messages['zh'][category]}。"
    elif language == "nl":
        metric.explanation = (
            f"Geschatte cadans uit zichtbare voetlandingen: ongeveer {cadence:.0f} "
            f"stappen/min, {messages['nl'][category]}."
        )
    else:
        metric.explanation = (
            f"Estimated cadence from visible foot strikes: approximately {cadence:.0f} spm, "
            f"{messages['en'][category]}."
        )


def _cadence_issue(metric: Metric, language: str) -> Issue:
    """Provide a conservative cadence focus with two gradual rhythm exercises."""
    assert metric.estimated_value is not None
    low = metric.estimated_value < 160
    if language.startswith("zh"):
        title = "步频低于目标" if low else "步频高于目标"
        cue = "逐步加快步频，不要刻意加大步幅。" if low else "保持放松，不要强迫自己加快脚步。"
        exercises = [
            Exercise(
                name="轻松节奏跑",
                category="跑步技术",
                sets=2,
                reps="5 分钟",
                frequency_per_week=2,
                reason="以舒适配速观察自然步频，再逐步调整节奏。",
            ),
            Exercise(
                name="短距离放松加速跑",
                category="跑步技术",
                sets=4,
                reps="20 秒",
                frequency_per_week=2,
                reason="练习轻快、放松的落脚，不强迫改变步幅。",
            ),
        ]
    elif language == "nl":
        title = "Cadans onder doel" if low else "Cadans boven doel"
        cue = "Verhoog je ritme geleidelijk zonder grotere passen te forceren." if low else (
            "Loop ontspannen en forceer geen sneller ritme."
        )
        exercises = [
            Exercise(
                name="Rustige ritmeloop",
                category="Looptechniek",
                sets=2,
                reps="5 minuten",
                frequency_per_week=2,
                reason="Observeer je natuurlijke cadans en pas het ritme geleidelijk aan.",
            ),
            Exercise(
                name="Korte ontspannen versnellingen",
                category="Looptechniek",
                sets=4,
                reps="20 seconden",
                frequency_per_week=2,
                reason="Oefen lichte, ontspannen voetlandingen zonder je paslengte te forceren.",
            ),
        ]
    else:
        title = "Cadence below target" if low else "Cadence above target"
        cue = "Increase rhythm gradually without forcing longer strides." if low else (
            "Stay relaxed; do not force a faster step rate."
        )
        exercises = [
            Exercise(
                name="Easy rhythm runs",
                category="Form drills",
                sets=2,
                reps="5 minutes",
                frequency_per_week=2,
                reason="Notice your natural cadence, then adjust the rhythm gradually.",
            ),
            Exercise(
                name="Short relaxed strides",
                category="Form drills",
                sets=4,
                reps="20 seconds",
                frequency_per_week=2,
                reason="Practice light, relaxed landings without forcing stride length.",
            ),
        ]
    return Issue(
        title=title,
        severity="High" if metric.status == "Needs work" else "Medium",
        explanation=f"{metric.explanation} {cue}",
        recommended_exercises=exercises,
    )


def _issue_mentions_cadence(issue: Issue) -> bool:
    text = " ".join(
        [
            issue.title,
            issue.explanation,
            *(exercise.name + " " + exercise.reason for exercise in issue.recommended_exercises),
        ]
    ).lower()
    return any(term in text for term in ("cadence", "step rate", "步频", "cadans"))


def _cadence_summary(confidence: float, metric: Metric, language: str) -> str:
    score = round(confidence * 100)
    if language.startswith("zh"):
        return f"综合动作评分 {score}%。{metric.explanation} 其他动作细节请参见下方指标。"
    if language == "nl":
        return f"Totale vormscore {score}%. {metric.explanation} Bekijk de overige bewegingsmetrieken hieronder."
    return f"Overall form score {score}%. {metric.explanation} See the other movement metrics below."


def _parse_issues(data: dict) -> list[Issue]:
    return [
        Issue(
            title=iss["title"],
            severity=iss["severity"],
            explanation=iss["explanation"],
            recommended_exercises=[Exercise(**e) for e in iss.get("recommended_exercises", [])],
        )
        for iss in data.get("issues", [])
    ]


def analyze_running_video(
    video_bytes: bytes,
    filename: str,
    language: str = "en",
    profile_context: Optional[AnalyzeProfileContext] = None,
) -> AnalysisResponse:
    api_key = os.environ.get("OPENAI_API_KEY")
    if not api_key:
        raise RuntimeError("OPENAI_API_KEY environment variable is not set.")
    suffix = Path(filename).suffix or ".mp4"
    with tempfile.NamedTemporaryFile(suffix=suffix, delete=False) as tmp:
        tmp.write(video_bytes)
        tmp_path = tmp.name
    try:
        frames_b64 = _extract_frames(tmp_path, num_frames=30)
    finally:
        os.unlink(tmp_path)
    if not frames_b64:
        raise ValueError("Could not extract frames from the uploaded video.")

    profile_text = _build_profile_context_text(profile_context)
    content: list[dict] = [{"type": "text", "text": "Analyze the running form shown in these video frames:" + profile_text}]
    for index, (timestamp, b64) in enumerate(frames_b64, start=1):
        content.append({"type": "text", "text": f"Frame {index} at {timestamp:.2f} seconds"})
        content.append({"type": "image_url", "image_url": {"url": f"data:image/jpeg;base64,{b64}", "detail": "low"}})

    client = OpenAI(api_key=api_key)
    data = _request_video_analysis(
        client,
        [
            {"role": "system", "content": _build_video_prompt(language, profile_context)},
            {"role": "user", "content": content},
        ],
    )

    # --- Parse LLM metrics into a lookup map ---
    llm_metrics = [Metric(**m) for m in data.get("metrics", [])]
    cadence = _cadence_from_strikes(data, frames_b64)
    for metric in llm_metrics:
        # Ignore any model-supplied numeric metric value; only the server-calculated
        # cadence from visible strike timestamps qualifies for this video route.
        metric.estimated_value = None
        metric.unit = None
        if metric.name == "Cadence" and cadence is not None and metric.status != "Not measurable":
            _reconcile_video_cadence(metric, cadence, language)
    metric_map: dict[str, Metric] = {m.name: m for m in llm_metrics}

    # --- Deterministic Form Score: weighted average of core biomechanical metrics ---
    # Weights reflect injury-risk significance (mirrors iOS analyze_from_metrics logic).
    # Cadence is excluded when "Not measurable" so it doesn't unfairly tank the score.
    form_components: list[tuple[float, float]] = []  # (score, weight)
    for metric_name, weight in [
        ("Cadence", 0.30),
        ("Overstride risk", 0.25),
        ("Trunk lean", 0.25),
        ("Knee valgus / hip stability", 0.20),
    ]:
        m = metric_map.get(metric_name)
        if m and m.status != "Not measurable":
            form_components.append((m.score, weight))

    if form_components:
        total_weight = sum(w for _, w in form_components)
        form_score = sum(s * w for s, w in form_components) / total_weight
    else:
        form_score = 0.5  # fallback when no core metrics are measurable

    # --- Quality factor: poor video reduces trust in the form score ---
    # A perfect video gives full form score. A poor video (0.4) caps it at ~70%.
    # This means good video does NOT inflate the score — only bad video deflates it.
    video_quality = float(data.get("video_quality_score", 0.7))
    quality_notes: list[str] = data.get("quality_notes", [])
    quality_factor = min(1.0, 0.70 + 0.30 * video_quality)
    confidence = round(form_score * quality_factor, 2)

    cadence_metric = metric_map.get("Cadence")
    issues = _parse_issues(data)
    summary = data["summary"]
    if cadence_metric and cadence_metric.estimated_value is not None:
        summary = _cadence_summary(confidence, cadence_metric, language)
        unrelated_issues = [issue for issue in issues if not _issue_mentions_cadence(issue)]
        issues = (
            [_cadence_issue(cadence_metric, language)] + unrelated_issues[:2]
            if cadence_metric.status != "Good"
            else unrelated_issues[:3]
        )

    return AnalysisResponse(
        summary=summary,
        confidence=confidence,
        metrics=llm_metrics,
        issues=issues,
        video_quality_score=round(video_quality, 2),
        quality_notes=quality_notes,
    )


def analyze_from_metrics(pose_input: PoseMetricsInput) -> AnalysisResponse:
    api_key = os.environ.get("OPENAI_API_KEY")
    if not api_key:
        raise RuntimeError("OPENAI_API_KEY environment variable is not set.")

    # Validate cadence_estimate_spm is within a reasonable range (50–300 spm).
    # A malicious client could supply an extreme value (e.g. 9999) that would
    # produce misleading explanations.  Clamp and warn rather than rejecting
    # outright so legitimate users with edge-case devices still get a report.
    if pose_input.cadence_estimate_spm < 50 or pose_input.cadence_estimate_spm > 300:
        original = pose_input.cadence_estimate_spm
        pose_input.cadence_estimate_spm = max(50.0, min(300.0, original))
        logger.warning(
            "cadence_estimate_spm %.1f is outside reasonable range [50, 300]; clamped to %.1f",
            original, pose_input.cadence_estimate_spm,
        )

    if pose_input.cadence_status == "Not measurable":
        cadence_explanation = "Cadence could not be measured from this clip. Ensure feet are visible and the video is 8+ seconds of steady running."
    else:
        cadence_explanation = f"Estimated cadence: {pose_input.cadence_estimate_spm:.0f} steps/min (target 160–180 spm). " + ("Consider smaller, quicker steps." if pose_input.cadence_status != "Good" else "Cadence is in the optimal range.")
    trunk_explanation = f"Average trunk angle: {abs(pose_input.trunk_lean_degrees):.1f}°. " + ("Check whether the runner is leaning from the hips instead of the ankles." if pose_input.trunk_lean_status != "Good" else "Trunk alignment looks solid.")
    quality_pct = int(pose_input.video_quality_score * 100)

    metrics = [
        Metric(name="Video quality", score=round(pose_input.video_quality_score, 2), status="Good" if pose_input.video_quality_score >= 0.75 else "Moderate" if pose_input.video_quality_score >= 0.55 else "Needs work", explanation=f"Pose detection rate {int(pose_input.pose_detection_rate * 100)}%. Higher quality means more trustworthy metrics."),
        Metric(
            name="Cadence",
            score=round(pose_input.cadence_score, 2),
            status=pose_input.cadence_status,
            explanation=cadence_explanation,
            estimated_value=(
                round(pose_input.cadence_estimate_spm)
                if pose_input.cadence_status != "Not measurable"
                else None
            ),
            unit="spm" if pose_input.cadence_status != "Not measurable" else None,
        ),
        Metric(name="Overstride risk", score=round(pose_input.overstride_risk_score, 2), status=pose_input.overstride_status, explanation="Foot landing position relative to hip center of mass. " + ("Foot may be landing ahead of the body." if pose_input.overstride_status != "Good" else "Foot strike looks well-positioned under the body.")),
        Metric(
            name="Trunk lean",
            score=round(pose_input.trunk_lean_score, 2),
            status=pose_input.trunk_lean_status,
            explanation=trunk_explanation,
            estimated_value=(
                round(abs(pose_input.trunk_lean_degrees), 1)
                if pose_input.trunk_lean_status != "Not measurable"
                else None
            ),
            unit="°" if pose_input.trunk_lean_status != "Not measurable" else None,
        ),
        Metric(name="Knee valgus / hip stability", score=round(pose_input.knee_valgus_risk_score, 2), status=pose_input.knee_valgus_status, explanation="Knee tracking relative to the hip-ankle alignment during stance. " + ("Inward knee collapse detected — suggests hip abductor control work." if pose_input.knee_valgus_status != "Good" else "Knee alignment during stance looks stable.")),
    ]
    if pose_input.vertical_oscillation_status != "Not measurable":
        metrics.append(Metric(name="Vertical oscillation", score=round(pose_input.vertical_oscillation_score, 2), status=pose_input.vertical_oscillation_status, explanation="Hip vertical bounce normalized to body height. " + ("Excessive bounce detected — aim for a quiet, gliding stride." if pose_input.vertical_oscillation_status != "Good" else "Vertical oscillation is in the efficient range.")))
    if pose_input.shoulder_elevation_status != "Not measurable":
        metrics.append(Metric(name="Shoulder elevation", score=round(pose_input.shoulder_elevation_score, 2), status=pose_input.shoulder_elevation_status, explanation="Shoulder-to-hip height ratio detecting hunching or raised/tense shoulders. " + ("Relax your shoulders and restore natural posture." if pose_input.shoulder_elevation_status != "Good" else "Shoulder posture looks relaxed and well-positioned.")))
    if pose_input.arm_swing_status != "Not measurable":
        metrics.append(Metric(name="Arm swing", score=round(pose_input.arm_swing_score, 2), status=pose_input.arm_swing_status, explanation="Elbow oscillation amplitude as a proxy for arm drive rhythm. " + ("Arm drive appears stiff or exaggerated — focus on relaxed 90° elbow swings." if pose_input.arm_swing_status != "Good" else "Arm swing rhythm looks natural and efficient.")))
    if pose_input.arm_crossing_status != "Not measurable":
        metrics.append(Metric(name="Arm crossing (knitting)", score=round(pose_input.arm_crossing_score, 2), status=pose_input.arm_crossing_status, explanation=f"Arm path relative to body midline. Dominant pattern: {pose_input.arm_crossing_direction}. " + ("Cross-body arm motion is elevated; drive elbows backward instead of across the torso." if pose_input.arm_crossing_status != "Good" else "Arm path remains mostly front-back with minimal cross-over.")))
    if pose_input.backward_elbow_drive_status != "Not measurable":
        metrics.append(Metric(name="Backward elbow drive", score=round(pose_input.backward_elbow_drive_score, 2), status=pose_input.backward_elbow_drive_status, explanation=f"Rearward elbow drive angle around {pose_input.backward_elbow_drive_angle_degrees:.1f}°. " + ("Limited rear arm drive may reduce stride rhythm and propulsion." if pose_input.backward_elbow_drive_status != "Good" else "Backward elbow drive supports strong rhythm and propulsion.")))
    if pose_input.elbow_angle_status != "Not measurable":
        metrics.append(Metric(name="Elbow angle", score=round(pose_input.elbow_angle_score, 2), status=pose_input.elbow_angle_status, explanation=f"Average elbow flexion around {pose_input.elbow_angle_degrees:.1f}°. " + ("Arm carriage may be too open or too tight; aim for compact relaxed elbows." if pose_input.elbow_angle_status != "Good" else "Elbow carriage is within an efficient range.")))
    if pose_input.shoulder_arm_independence_status != "Not measurable":
        metrics.append(Metric(name="Shoulder-arm independence", score=round(pose_input.shoulder_arm_independence_score, 2), status=pose_input.shoulder_arm_independence_status, explanation="Coupling between shoulder rotation and arm swing. " + ("Arms appear tied to torso rotation; maintain relaxed shoulders and independent arm rhythm." if pose_input.shoulder_arm_independence_status != "Good" else "Arms move independently of torso rotation, supporting efficiency.")))
    if pose_input.pelvic_drop_status != "Not measurable":
        metrics.append(Metric(name="Pelvic drop / hip symmetry", score=round(pose_input.pelvic_drop_score, 2), status=pose_input.pelvic_drop_status, explanation="Left-right hip height symmetry during running. " + ("Pelvic drop detected — suggests weak glute medius or hip abductor imbalance." if pose_input.pelvic_drop_status != "Good" else "Hip symmetry looks balanced through the gait cycle.")))
    if pose_input.step_symmetry_status != "Not measurable":
        metrics.append(Metric(name="Step symmetry", score=round(pose_input.step_symmetry_score, 2), status=pose_input.step_symmetry_status, explanation="Left-right ankle oscillation amplitude balance. " + ("Asymmetric stride detected — one leg is doing more work than the other, increasing injury risk." if pose_input.step_symmetry_status != "Good" else "Step symmetry looks well-balanced between left and right sides.")))
    if pose_input.head_forward_status != "Not measurable":
        metrics.append(Metric(name="Head forward position", score=round(pose_input.head_forward_score, 2), status=pose_input.head_forward_status, explanation="Nose horizontal offset from shoulder line, indicating forward head posture. " + ("Forward head detected — chin tuck and gaze-forward cues recommended." if pose_input.head_forward_status != "Good" else "Head position looks well-aligned over the shoulders.")))
    metrics.extend([
        Metric(name="Posture score", score=round(pose_input.posture_score, 2), status="Good" if pose_input.posture_score >= 0.75 else "Moderate" if pose_input.posture_score >= 0.50 else "Needs work", explanation="Composite posture score across trunk lean, shoulder elevation, and head position."),
        Metric(name="Efficiency score", score=round(pose_input.efficiency_score, 2), status="Good" if pose_input.efficiency_score >= 0.75 else "Moderate" if pose_input.efficiency_score >= 0.50 else "Needs work", explanation="Composite efficiency score across cadence, overstride risk, and vertical oscillation."),
        Metric(name="Stability score", score=round(pose_input.stability_score, 2), status="Good" if pose_input.stability_score >= 0.75 else "Moderate" if pose_input.stability_score >= 0.50 else "Needs work", explanation="Composite stability score across knee tracking, pelvic control, and left-right step symmetry."),
        Metric(name="Propulsion score", score=round(pose_input.propulsion_score, 2), status="Good" if pose_input.propulsion_score >= 0.75 else "Moderate" if pose_input.propulsion_score >= 0.50 else "Needs work", explanation="Composite propulsion score across cadence, overstride control, and backward elbow drive."),
        Metric(name="Arm mechanics score", score=round(pose_input.arm_mechanics_score, 2), status="Good" if pose_input.arm_mechanics_score >= 0.75 else "Moderate" if pose_input.arm_mechanics_score >= 0.50 else "Needs work", explanation="Composite arm mechanics score across arm swing, crossing, elbow angle, drive, and shoulder-arm independence."),
        Metric(name="Symmetry score", score=round(pose_input.symmetry_score, 2), status="Good" if pose_input.symmetry_score >= 0.75 else "Moderate" if pose_input.symmetry_score >= 0.50 else "Needs work", explanation="Composite left-right symmetry score for lower-body and arm swing balance."),
        Metric(name="Injury risk score", score=round(pose_input.injury_risk_score, 2), status="Needs work" if pose_input.injury_risk_score >= 0.65 else "Moderate" if pose_input.injury_risk_score >= 0.40 else "Good", explanation="Estimated injury likelihood derived from instability, asymmetry, overstride, and load-transfer metrics."),
    ])

    all_notes = pose_input.notes + pose_input.quality_notes
    notes_str = " Notes: " + "; ".join(all_notes) if all_notes else ""
    vert_osc_line = f"\n- Vertical oscillation: score {pose_input.vertical_oscillation_score:.2f} | {pose_input.vertical_oscillation_status}" if pose_input.vertical_oscillation_status != "Not measurable" else ""
    shoulder_line = f"\n- Shoulder elevation: score {pose_input.shoulder_elevation_score:.2f} | {pose_input.shoulder_elevation_status}" if pose_input.shoulder_elevation_status != "Not measurable" else ""
    arm_swing_line = f"\n- Arm swing: score {pose_input.arm_swing_score:.2f} | {pose_input.arm_swing_status}" if pose_input.arm_swing_status != "Not measurable" else ""
    arm_cross_line = f"\n- Arm crossing (knitting): score {pose_input.arm_crossing_score:.2f} | {pose_input.arm_crossing_status} | direction {pose_input.arm_crossing_direction}" if pose_input.arm_crossing_status != "Not measurable" else ""
    elbow_drive_line = f"\n- Backward elbow drive: {pose_input.backward_elbow_drive_angle_degrees:.1f}° | score {pose_input.backward_elbow_drive_score:.2f} | {pose_input.backward_elbow_drive_status}" if pose_input.backward_elbow_drive_status != "Not measurable" else ""
    elbow_angle_line = f"\n- Elbow angle: {pose_input.elbow_angle_degrees:.1f}° | score {pose_input.elbow_angle_score:.2f} | {pose_input.elbow_angle_status}" if pose_input.elbow_angle_status != "Not measurable" else ""
    shoulder_arm_line = f"\n- Shoulder-arm independence: score {pose_input.shoulder_arm_independence_score:.2f} | {pose_input.shoulder_arm_independence_status}" if pose_input.shoulder_arm_independence_status != "Not measurable" else ""
    pelvic_drop_line = f"\n- Pelvic drop / hip symmetry: score {pose_input.pelvic_drop_score:.2f} | {pose_input.pelvic_drop_status}" if pose_input.pelvic_drop_status != "Not measurable" else ""
    step_symmetry_line = f"\n- Step symmetry: score {pose_input.step_symmetry_score:.2f} | {pose_input.step_symmetry_status}" if pose_input.step_symmetry_status != "Not measurable" else ""
    head_forward_line = f"\n- Head forward position: score {pose_input.head_forward_score:.2f} | {pose_input.head_forward_status}" if pose_input.head_forward_status != "Not measurable" else ""
    composite_scores_line = f"\n- Composite scores (0-100): posture {pose_input.posture_score * 100:.0f}, efficiency {pose_input.efficiency_score * 100:.0f}, stability {pose_input.stability_score * 100:.0f}, propulsion {pose_input.propulsion_score * 100:.0f}, arm mechanics {pose_input.arm_mechanics_score * 100:.0f}, symmetry {pose_input.symmetry_score * 100:.0f}, injury risk {pose_input.injury_risk_score * 100:.0f}"
    profile_lines: list[str] = []
    if pose_input.gender:
        profile_lines.append(f"- Gender: {pose_input.gender}")
    if pose_input.shoe_size:
        profile_lines.append(f"- Shoe size: {pose_input.shoe_size}")
    if pose_input.leg_length_cm is not None:
        profile_lines.append(f"- Leg length: {pose_input.leg_length_cm:.1f} cm")
    if pose_input.shoe_brand_model:
        profile_lines.append(f"- Shoe brand/model: {pose_input.shoe_brand_model}")
    profile_context_block = "\nRunner profile context (self-reported):\n" + "\n".join(profile_lines) if profile_lines else ""
    user_message = f"""Running form metrics from on-device Apple Vision pose detection:
- Capture mode: {pose_input.video_mode}
- Video quality: {quality_pct}% | pose detection rate {pose_input.pose_detection_rate:.2f}
- Cadence: {pose_input.cadence_estimate_spm:.0f} steps/min | score {pose_input.cadence_score:.2f} | {pose_input.cadence_status}
- Overstride risk: score {pose_input.overstride_risk_score:.2f} | {pose_input.overstride_status}
- Trunk lean: {pose_input.trunk_lean_degrees:.1f}° | score {pose_input.trunk_lean_score:.2f} | {pose_input.trunk_lean_status}
- Knee valgus / hip stability: score {pose_input.knee_valgus_risk_score:.2f} | {pose_input.knee_valgus_status}{vert_osc_line}{shoulder_line}{arm_swing_line}{arm_cross_line}{elbow_drive_line}{elbow_angle_line}{shoulder_arm_line}{pelvic_drop_line}{step_symmetry_line}{head_forward_line}{composite_scores_line}
- Frames analyzed: {pose_input.frame_count} over {pose_input.video_duration_seconds:.1f}s{notes_str}
{profile_context_block}
Generate targeted coaching issues and exercise recommendations based on these measurements."""

    client = OpenAI(api_key=api_key)
    response = client.chat.completions.create(
        model="gpt-4o",
        messages=[{"role": "system", "content": _build_metrics_prompt(pose_input.language)}, {"role": "user", "content": user_message}],
        max_tokens=1500,
        temperature=0.2,
        response_format={"type": "json_object"},
    )
    data = _parse_llm_json(response.choices[0].message.content, "analyze_from_metrics")

    # --- Form Score: weighted average of biomechanical metric values ---
    # Cadence is excluded when "Not measurable" so it doesn't unfairly tank the score.
    # Weights reflect injury-risk significance: cadence + overstride highest.
    form_components: list[tuple[float, float]] = []  # (score, weight)
    if pose_input.cadence_status != "Not measurable":
        form_components.append((pose_input.cadence_score, 0.30))
    form_components.append((pose_input.overstride_risk_score, 0.25))
    form_components.append((pose_input.trunk_lean_score, 0.25))
    form_components.append((pose_input.knee_valgus_risk_score, 0.20))

    total_weight = sum(w for _, w in form_components)
    form_score = sum(s * w for s, w in form_components) / total_weight

    # --- Quality factor: poor video reduces trust in the form score ---
    # A perfect video gives full form score. A poor video (0.4) caps it at ~70%.
    # This means good video does NOT inflate the score — only bad video deflates it.
    quality_factor = min(1.0, 0.70 + 0.30 * pose_input.video_quality_score)
    final_score = round(form_score * quality_factor, 2)

    return AnalysisResponse(
        summary=data["summary"],
        confidence=final_score,
        metrics=metrics,
        issues=_parse_issues(data),
        video_quality_score=round(pose_input.video_quality_score, 2),
        quality_notes=pose_input.quality_notes,
    )


def generate_plan(plan_input: TrainingPlanInput) -> TrainingPlanResponse:
    return generate_training_plan(plan_input)
