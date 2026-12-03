"""Private binary image normalization endpoint."""

import asyncio

from fastapi import APIRouter, Request
from fastapi.concurrency import run_in_threadpool
from fastapi.responses import JSONResponse, Response
from python_multipart import MultipartParser
from python_multipart.exceptions import MultipartParseError
from python_multipart.multipart import parse_options_header

from preprocessing_service.services.image_normalizer import (
    ImageNormalizationError,
    normalize_image,
)

router = APIRouter(prefix="/v1/image", tags=["image"])
_capacity = asyncio.Semaphore(1)
_safe_headers = {"Cache-Control": "no-store", "X-Content-Type-Options": "nosniff"}


@router.post("/normalize")
async def normalize(request: Request) -> Response:
    settings = request.app.state.settings
    try:
        data, media_type = await _read_file_part(request, settings.image_max_file_size_bytes)
    except ImageNormalizationError as exc:
        return _error(exc)
    if _capacity.locked():
        return _error(ImageNormalizationError(
            503, "PREPROCESSING_SERVICE_UNAVAILABLE", "Image preprocessing is unavailable"
        ))
    async with _capacity:
        try:
            content, media_type, width, height = await run_in_threadpool(
                normalize_image, data, media_type, settings
            )
        except ImageNormalizationError as exc:
            return _error(exc)
        except Exception:  # noqa: BLE001 - untrusted parser/resource boundary
            return _error(ImageNormalizationError(
                503, "PREPROCESSING_SERVICE_UNAVAILABLE", "Image preprocessing is unavailable"
            ))
    return Response(content, media_type=media_type, headers={
        **_safe_headers,
        "X-Image-Width": str(width),
        "X-Image-Height": str(height),
        "X-Image-Normalization-Version": "pillow-v1",
    })


async def _read_file_part(request: Request, max_bytes: int) -> tuple[bytes, str]:
    """Parse one multipart part in bounded memory; never spool originals to disk."""
    try:
        media, options = parse_options_header(request.headers.get("content-type", "").encode("ascii"))
    except (UnicodeError, ValueError) as exc:
        raise ImageNormalizationError(422, "INVALID_IMAGE", "The image could not be decoded") from exc
    boundary = options.get(b"boundary", b"")
    if media != b"multipart/form-data" or not boundary or len(boundary) > 200:
        raise ImageNormalizationError(422, "INVALID_IMAGE", "The image could not be decoded")
    content = bytearray()
    headers: dict[bytes, bytes] = {}
    field = bytearray()
    value = bytearray()
    count = 0
    ended = False
    part_media_type = ""

    def on_part_begin() -> None:
        nonlocal count
        count += 1
        if count != 1:
            raise ImageNormalizationError(422, "INVALID_IMAGE", "The image could not be decoded")

    def on_header_field(data: bytes, start: int, end: int) -> None:
        field.extend(data[start:end])

    def on_header_value(data: bytes, start: int, end: int) -> None:
        value.extend(data[start:end])

    def on_header_end() -> None:
        name = bytes(field).lower()
        if name in headers:
            raise ImageNormalizationError(422, "INVALID_IMAGE", "The image could not be decoded")
        headers[name] = bytes(value)
        field.clear()
        value.clear()

    def on_headers_finished() -> None:
        nonlocal part_media_type
        disposition, params = parse_options_header(headers.get(b"content-disposition", b""))
        if disposition != b"form-data" or params.get(b"name") != b"file":
            raise ImageNormalizationError(422, "INVALID_IMAGE", "The image could not be decoded")
        try:
            part_media_type = headers.get(b"content-type", b"").decode("ascii")
        except UnicodeError as exc:
            raise ImageNormalizationError(
                415, "UNSUPPORTED_IMAGE_MEDIA_TYPE", "Only JPEG and PNG are supported"
            ) from exc
        if part_media_type not in ("image/jpeg", "image/png"):
            raise ImageNormalizationError(
                415, "UNSUPPORTED_IMAGE_MEDIA_TYPE", "Only JPEG and PNG are supported"
            )

    def on_part_data(data: bytes, start: int, end: int) -> None:
        if len(content) + end - start > max_bytes:
            raise ImageNormalizationError(
                413, "IMAGE_TOO_LARGE", "The image exceeds the configured size limit"
            )
        content.extend(data[start:end])

    def on_end() -> None:
        nonlocal ended
        ended = True

    parser = MultipartParser(boundary, {
        "on_part_begin": on_part_begin,
        "on_header_field": on_header_field,
        "on_header_value": on_header_value,
        "on_header_end": on_header_end,
        "on_headers_finished": on_headers_finished,
        "on_part_data": on_part_data,
        "on_end": on_end,
    })
    total = 0
    try:
        async for chunk in request.stream():
            total += len(chunk)
            if total > max_bytes + 65_536:
                raise ImageNormalizationError(
                    413, "IMAGE_TOO_LARGE", "The image exceeds the configured size limit"
                )
            parser.write(chunk)
        parser.finalize()
    except MultipartParseError as exc:
        raise ImageNormalizationError(422, "INVALID_IMAGE", "The image could not be decoded") from exc
    if not ended or count != 1 or not content:
        raise ImageNormalizationError(422, "INVALID_IMAGE", "The image could not be decoded")
    return bytes(content), part_media_type


def _error(exc: ImageNormalizationError) -> JSONResponse:
    return JSONResponse(
        status_code=exc.status_code,
        content={"code": exc.code, "message": exc.message},
        headers=_safe_headers,
    )
