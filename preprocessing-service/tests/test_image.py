from io import BytesIO

import pytest
from fastapi.testclient import TestClient
from PIL import Image, ImageCms, PngImagePlugin

from preprocessing_service.core.config import Settings
from preprocessing_service.main import create_app
from preprocessing_service.services.image_normalizer import ImageNormalizationError, normalize_image


def sample(format: str, *, exif: bool = False, metadata: bool = False,
           orientation: int = 6) -> bytes:
    image = Image.new("RGBA" if format == "PNG" else "RGB", (3, 2), (230, 20, 40))
    output = BytesIO()
    options = {}
    if exif:
        tags = Image.Exif()
        tags[274] = orientation
        tags[270] = "private description"
        options["exif"] = tags
    if metadata:
        info = PngImagePlugin.PngInfo()
        info.add_text("private", "sensitive value")
        options["pnginfo"] = info
    image.save(output, format, **options)
    return output.getvalue()


@pytest.mark.parametrize("format,mime", [("JPEG", "image/jpeg"), ("PNG", "image/png")])
def test_binary_response_and_metadata_removal(format: str, mime: str) -> None:
    with TestClient(create_app()) as client:
        response = client.post("/v1/image/normalize", files={
            "file": ("private-name", sample(format, exif=format == "JPEG",
                                          metadata=format == "PNG"), mime)
        })
    assert response.status_code == 200
    assert response.headers["content-type"] == mime
    assert response.headers["x-image-normalization-version"] == "pillow-v1"
    assert response.headers["cache-control"] == "no-store"
    assert response.headers["x-content-type-options"] == "nosniff"
    with Image.open(BytesIO(response.content)) as image:
        image.load()
        assert image.size == ((2, 3) if format == "JPEG" else (3, 2))
        assert response.headers["x-image-width"] == str(image.width)
        assert response.headers["x-image-height"] == str(image.height)
        assert not image.getexif()
        assert "private" not in image.info
        if format == "PNG":
            assert image.mode == "RGBA"
    assert b"private" not in response.content


@pytest.mark.parametrize("payload,mime,status,code", [
    (b"", "image/jpeg", 422, "INVALID_IMAGE"),
    (b"bad", "image/png", 415, "UNSUPPORTED_IMAGE_MEDIA_TYPE"),
    (sample("PNG"), "image/jpeg", 415, "UNSUPPORTED_IMAGE_MEDIA_TYPE"),
    (sample("JPEG")[:-8], "image/jpeg", 422, "INVALID_IMAGE"),
    (sample("PNG")[:-8], "image/png", 422, "INVALID_IMAGE"),
    (sample("PNG"), "application/pdf", 415, "UNSUPPORTED_IMAGE_MEDIA_TYPE"),
])
def test_rejects_invalid_input(payload: bytes, mime: str, status: int, code: str) -> None:
    with TestClient(create_app()) as client:
        response = client.post("/v1/image/normalize", files={"file": ("secret", payload, mime)})
    assert response.status_code == status
    assert response.json()["code"] == code
    assert "secret" not in response.text


def test_input_output_and_pixel_limits() -> None:
    data = sample("PNG")
    for config, code in [
        ({"image_max_file_size_bytes": len(data) - 1}, "IMAGE_TOO_LARGE"),
        ({"image_max_output_size_bytes": 1}, "IMAGE_TOO_LARGE"),
        ({"image_max_pixels": 5}, "IMAGE_DIMENSION_LIMIT_EXCEEDED"),
    ]:
        with pytest.raises(ImageNormalizationError) as error:
            normalize_image(data, "image/png", Settings(**config))
        assert error.value.code == code


def test_repeated_normalization_does_not_mutate_input() -> None:
    data = sample("PNG")
    for _ in range(10):
        content, mime, width, height = normalize_image(data, "image/png", Settings())
        assert (mime, width, height) == ("image/png", 3, 2)
        assert content
    assert data == sample("PNG")


@pytest.mark.parametrize("orientation", [6, 8])
def test_exif_quarter_turns_swap_dimensions(orientation: int) -> None:
    content, mime, width, height = normalize_image(
        sample("JPEG", exif=True, orientation=orientation), "image/jpeg", Settings()
    )
    assert (mime, width, height) == ("image/jpeg", 2, 3)
    with Image.open(BytesIO(content)) as image:
        assert not image.getexif()


def test_multipart_requires_exactly_one_file_without_echoing_names() -> None:
    data = sample("PNG")
    with TestClient(create_app()) as client:
        repeated = client.post("/v1/image/normalize", files=[
            ("file", ("secret-1.png", data, "image/png")),
            ("file", ("secret-2.png", data, "image/png")),
        ])
        wrong_field = client.post("/v1/image/normalize", files={
            "other": ("secret.png", data, "image/png")
        })
        malformed = client.post("/v1/image/normalize", content=b"broken",
                                headers={"content-type": "multipart/form-data; boundary=abc"})
    for response in (repeated, wrong_field, malformed):
        assert response.status_code == 422
        assert response.json()["code"] == "INVALID_IMAGE"
        assert "secret" not in response.text


@pytest.mark.parametrize("mode,transparent", [
    ("P", 0), ("L", 0), ("RGB", (255, 0, 0)),
])
def test_png_trns_alpha_survives_normalization(mode: str, transparent: int | tuple[int, ...]) -> None:
    image = Image.new(mode, (2, 1), (255, 0, 0) if mode == "RGB" else 0)
    if mode == "P":
        image.putpalette([255, 0, 0, 0, 255, 0] + [0, 0, 0] * 254)
    source = BytesIO()
    image.save(source, "PNG", transparency=transparent)
    content, _, _, _ = normalize_image(source.getvalue(), "image/png", Settings())
    with Image.open(BytesIO(content)) as result:
        assert result.convert("RGBA").getpixel((0, 0))[3] == 0


def test_jpeg_rejects_content_after_real_end_marker() -> None:
    original = sample("JPEG")
    with pytest.raises(ImageNormalizationError) as error:
        normalize_image(original + b"synthetic-extra\xff\xd9", "image/jpeg", Settings())
    assert error.value.code == "INVALID_IMAGE"


@pytest.mark.parametrize("payload", [
    sample("PNG")[:-1] + b"\x00",  # broken IEND CRC
    sample("PNG") + b"synthetic-extra",  # data after IEND
])
def test_png_rejects_crc_damage_and_trailing_content(payload: bytes) -> None:
    with pytest.raises(ImageNormalizationError) as error:
        normalize_image(payload, "image/png", Settings())
    assert error.value.code == "INVALID_IMAGE"


def test_tagged_png_preserves_alpha_without_inheriting_icc() -> None:
    profile = ImageCms.ImageCmsProfile(ImageCms.createProfile("sRGB")).tobytes()
    source = BytesIO()
    Image.new("RGBA", (2, 1), (120, 80, 40, 17)).save(
        source, "PNG", icc_profile=profile
    )
    content, _, _, _ = normalize_image(source.getvalue(), "image/png", Settings())
    with Image.open(BytesIO(content)) as result:
        assert result.mode == "RGBA"
        assert result.getpixel((0, 0)) == (120, 80, 40, 17)
        assert "icc_profile" not in result.info


def test_untagged_cmyk_jpeg_is_rejected() -> None:
    source = BytesIO()
    Image.new("CMYK", (2, 1), (0, 120, 60, 0)).save(source, "JPEG")
    with pytest.raises(ImageNormalizationError) as error:
        normalize_image(source.getvalue(), "image/jpeg", Settings())
    assert error.value.code == "INVALID_IMAGE"


def test_animated_png_is_rejected() -> None:
    source = BytesIO()
    Image.new("RGBA", (2, 1), "red").save(
        source, "PNG", save_all=True,
        append_images=[Image.new("RGBA", (2, 1), "blue")], duration=100
    )
    with pytest.raises(ImageNormalizationError) as error:
        normalize_image(source.getvalue(), "image/png", Settings())
    assert error.value.code == "UNSUPPORTED_IMAGE_MEDIA_TYPE"


def test_invalid_image_does_not_interrupt_health_or_other_routes() -> None:
    with TestClient(create_app()) as client:
        failure = client.post("/v1/image/normalize", files={
            "file": ("secret.png", b"bad", "image/png")
        })
        health = client.get("/health")
        pdf = client.post("/v1/pdf/inspect", files={
            "file": ("invalid.pdf", b"bad", "application/pdf")
        })
        audio = client.post("/v1/audio/transcribe", files={
            "file": ("invalid.wav", b"bad", "application/octet-stream")
        })
    assert failure.status_code in (415, 422)
    assert health.status_code == 200
    assert pdf.status_code in (415, 422)
    assert audio.status_code == 415


def test_streamed_multipart_enforces_limit_without_content_length() -> None:
    payload = sample("PNG")
    boundary = b"audit-boundary"
    body = (b"--" + boundary + b"\r\n"
            b"Content-Disposition: form-data; name=\"file\"; filename=\"secret.png\"\r\n"
            b"Content-Type: image/png\r\n\r\n" + payload + b"\r\n--" + boundary + b"--\r\n")

    def chunks():
        for offset in range(0, len(body), 7):
            yield body[offset:offset + 7]

    headers = {"content-type": "multipart/form-data; boundary=audit-boundary"}
    with TestClient(create_app()) as client:
        accepted = client.post("/v1/image/normalize", content=chunks(), headers=headers)
    assert accepted.status_code == 200
    with TestClient(create_app(Settings(image_max_file_size_bytes=len(payload) - 1))) as client:
        rejected = client.post("/v1/image/normalize", content=chunks(), headers={
            **headers, "content-length": "1"
        })
    assert rejected.status_code == 413
    assert rejected.json()["code"] == "IMAGE_TOO_LARGE"


def test_malformed_multipart_headers_and_premature_end_are_sanitized() -> None:
    payload = sample("PNG")
    prefix = (b"--audit\r\nContent-Disposition: form-data; name=\"file\"\r\n"
              b"Content-Type: image/png\r\n\r\n")
    cases = [
        (prefix + payload, 422),
        (prefix.replace(b"image/png", b"image/png\xff") + payload + b"\r\n--audit--\r\n", 415),
    ]
    with TestClient(create_app()) as client:
        missing_boundary = client.post("/v1/image/normalize", content=b"broken", headers={
            "content-type": "multipart/form-data"
        })
        assert missing_boundary.status_code == 422
        for body, status in cases:
            response = client.post("/v1/image/normalize", content=body, headers={
                "content-type": "multipart/form-data; boundary=audit"
            })
            assert response.status_code == status
            assert "secret" not in response.text
