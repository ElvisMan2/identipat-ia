"""Bounded JPEG/PNG normalization without storage or inference."""

import warnings
import zlib
from io import BytesIO

from PIL import Image, ImageCms, ImageOps, UnidentifiedImageError

from preprocessing_service.core.config import Settings

VERSION = "pillow-v1"
SIGNATURES = {
    "image/jpeg": b"\xff\xd8\xff",
    "image/png": b"\x89PNG\r\n\x1a\n",
}


class ImageNormalizationError(Exception):
    def __init__(self, status_code: int, code: str, message: str) -> None:
        super().__init__(message)
        self.status_code = status_code
        self.code = code
        self.message = message


INVALID = (422, "INVALID_IMAGE", "The image could not be decoded")
DIMENSIONS = (422, "IMAGE_DIMENSION_LIMIT_EXCEEDED", "The image exceeds the dimension limit")
UNSUPPORTED = (415, "UNSUPPORTED_IMAGE_MEDIA_TYPE", "Only JPEG and PNG are supported")
TOO_LARGE = (413, "IMAGE_TOO_LARGE", "The image exceeds the configured size limit")


def normalize_image(data: bytes, media_type: str, settings: Settings) -> tuple[bytes, str, int, int]:
    if not data:
        raise ImageNormalizationError(*INVALID)
    if media_type not in SIGNATURES or not data.startswith(SIGNATURES[media_type]):
        raise ImageNormalizationError(*UNSUPPORTED)
    if len(data) > settings.image_max_file_size_bytes:
        raise ImageNormalizationError(*TOO_LARGE)
    if media_type == "image/png":
        _validate_png_chunks(data)
    else:
        _validate_jpeg_structure(data)
    with warnings.catch_warnings():
        warnings.simplefilter("error", Image.DecompressionBombWarning)
        try:
            with Image.open(BytesIO(data)) as source:
                expected_format = "JPEG" if media_type == "image/jpeg" else "PNG"
                if source.format != expected_format or getattr(source, "n_frames", 1) != 1:
                    raise ImageNormalizationError(*UNSUPPORTED)
                width, height = source.size
                if width <= 0 or height <= 0 or width * height > settings.image_max_pixels:
                    raise ImageNormalizationError(*DIMENSIONS)
                source.load()
                oriented = ImageOps.exif_transpose(source)
                if oriented.width * oriented.height > settings.image_max_pixels:
                    raise ImageNormalizationError(*DIMENSIONS)
                pixels = _convert_colors(oriented, source.info.get("icc_profile"), media_type)
                # Copy pixel values into a fresh image so EXIF, PNG text and ancillary
                # chunks cannot be inherited from the decoder's metadata dictionary.
                clean = Image.frombytes(pixels.mode, pixels.size, pixels.tobytes())
                output = BytesIO()
                if media_type == "image/jpeg":
                    clean.save(output, "JPEG", quality=90, subsampling=0, optimize=False)
                else:
                    clean.save(output, "PNG", compress_level=6)
                result = output.getvalue()
                if len(result) > settings.image_max_output_size_bytes:
                    raise ImageNormalizationError(*TOO_LARGE)
                with Image.open(BytesIO(result)) as check:
                    if check.format != expected_format or check.size != clean.size:
                        raise ImageNormalizationError(*INVALID)
                    check.load()
                return result, media_type, clean.width, clean.height
        except ImageNormalizationError:
            raise
        except (Image.DecompressionBombError, Image.DecompressionBombWarning) as exc:
            raise ImageNormalizationError(*DIMENSIONS) from exc
        except (UnidentifiedImageError, OSError, ValueError, SyntaxError, TypeError) as exc:
            raise ImageNormalizationError(*INVALID) from exc


def _convert_colors(image: Image.Image, icc_profile: bytes | None, media_type: str) -> Image.Image:
    alpha = (image.convert("RGBA").getchannel("A")
             if media_type == "image/png" and "transparency" in image.info else None)
    if icc_profile:
        try:
            profile = ImageCms.ImageCmsProfile(BytesIO(icc_profile))
            target = ImageCms.createProfile("sRGB")
            if image.mode in ("RGBA", "LA"):
                alpha = image.getchannel("A")
                rgb = ImageCms.profileToProfile(image.convert("RGB"), profile, target, outputMode="RGB")
                rgb.putalpha(alpha)
                image = rgb
            else:
                image = ImageCms.profileToProfile(
                    image.convert("RGB") if image.mode == "P" else image,
                    profile, target, outputMode="RGB"
                )
                if alpha is not None:
                    image.putalpha(alpha)
        except (OSError, ValueError, TypeError) as exc:
            raise ImageNormalizationError(*INVALID) from exc
    elif image.mode == "CMYK":
        # An untagged CMYK source has no reliable conversion to sRGB.
        raise ImageNormalizationError(*INVALID)
    if media_type == "image/jpeg":
        return image.convert("RGB") if image.mode not in ("RGB", "L") else image
    if alpha is not None and image.mode != "RGBA":
        return image.convert("RGBA")
    if image.mode in ("RGBA", "RGB", "L", "LA"):
        return image
    return image.convert("RGBA" if "transparency" in image.info else "RGB")


def _validate_png_chunks(data: bytes) -> None:
    offset = 8
    saw_iend = False
    while offset + 12 <= len(data):
        length = int.from_bytes(data[offset:offset + 4], "big")
        end = offset + 12 + length
        if length > len(data) - offset - 12:
            raise ImageNormalizationError(*INVALID)
        chunk = data[offset + 4:offset + 8]
        expected_crc = int.from_bytes(data[end - 4:end], "big")
        actual_crc = zlib.crc32(data[offset + 4:end - 4])
        if expected_crc != actual_crc:
            raise ImageNormalizationError(*INVALID)
        if chunk == b"IEND":
            saw_iend = length == 0 and end == len(data)
            break
        offset = end
    if not saw_iend:
        raise ImageNormalizationError(*INVALID)


def _validate_jpeg_structure(data: bytes) -> None:
    """Locate the real EOI marker, respecting segment lengths and entropy stuffing."""
    offset = 2  # SOI
    in_entropy = False
    saw_scan = False
    while offset < len(data):
        if data[offset] != 0xFF:
            if in_entropy:
                offset += 1
                continue
            raise ImageNormalizationError(*INVALID)
        while offset < len(data) and data[offset] == 0xFF:
            offset += 1
        if offset >= len(data):
            raise ImageNormalizationError(*INVALID)
        marker = data[offset]
        offset += 1
        if in_entropy and (marker == 0x00 or 0xD0 <= marker <= 0xD7):
            continue
        in_entropy = False
        if marker == 0xD9:
            if not saw_scan or offset != len(data):
                raise ImageNormalizationError(*INVALID)
            return
        if marker == 0xD8 or marker == 0x00 or 0xD0 <= marker <= 0xD7:
            raise ImageNormalizationError(*INVALID)
        if marker == 0x01:  # standalone TEM marker
            continue
        if offset + 2 > len(data):
            raise ImageNormalizationError(*INVALID)
        length = int.from_bytes(data[offset:offset + 2], "big")
        if length < 2 or length > len(data) - offset:
            raise ImageNormalizationError(*INVALID)
        offset += length
        if marker == 0xDA:
            in_entropy = True
            saw_scan = True
    raise ImageNormalizationError(*INVALID)
