from types import SimpleNamespace
from unittest.mock import Mock

import pytest

from app.analyzer import _request_video_analysis


def _response(content, *, finish_reason="stop", response_id="response-1"):
    return SimpleNamespace(
        id=response_id,
        model="gpt-4o",
        choices=[
            SimpleNamespace(
                message=SimpleNamespace(content=content),
                finish_reason=finish_reason,
            )
        ],
        usage=SimpleNamespace(total_tokens=123),
    )


def _client(*responses):
    client = Mock()
    client.chat.completions.create.side_effect = responses
    return client


def test_video_analysis_does_not_retry_valid_content():
    client = _client(_response('{"summary": "ok"}'))

    result = _request_video_analysis(client, [{"role": "user", "content": "analyze"}])

    assert result == {"summary": "ok"}
    assert client.chat.completions.create.call_count == 1


def test_video_analysis_retries_empty_content_once_then_succeeds(caplog):
    client = _client(
        _response(None, finish_reason="length", response_id="empty-response"),
        _response('{"summary": "recovered"}', response_id="retry-response"),
    )

    result = _request_video_analysis(client, [{"role": "user", "content": "analyze"}])

    assert result == {"summary": "recovered"}
    assert client.chat.completions.create.call_count == 2
    assert "finish_reason=length" in caplog.text
    assert "response_id=empty-response" in caplog.text


def test_video_analysis_stops_after_one_retry_for_invalid_content():
    client = _client(
        _response("not-json", response_id="invalid-1"),
        _response("", response_id="invalid-2"),
    )

    with pytest.raises(RuntimeError, match="after one retry"):
        _request_video_analysis(client, [{"role": "user", "content": "analyze"}])

    assert client.chat.completions.create.call_count == 2
