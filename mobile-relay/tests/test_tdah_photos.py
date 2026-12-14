"""Photo files of the TDAH app (issue #61): stored by the relay next to its database, kept as long as their drop
exists, deleted with it (decided 2026-12-14). A file_ref is an opaque name, never a path."""
import os
import sys
import time
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from tdah_photos import MAX_PHOTO_BYTES, PhotoRejected, PhotoStore

JPEG = b"\xff\xd8\xff\xe0" + b"\x00" * 64
PNG = b"\x89PNG\r\n\x1a\n" + b"\x00" * 64
WEBP = b"RIFF\x00\x00\x00\x00WEBPVP8 " + b"\x00" * 64


@pytest.fixture
def photos(tmp_path):
    return PhotoStore(str(tmp_path / "photos"))


def test_a_saved_photo_gets_an_opaque_ref_and_its_bytes_are_kept(photos):
    ref = photos.save(JPEG, "image/jpeg")
    assert ref.endswith(".jpg") and "/" not in ref and ".." not in ref
    assert photos.exists(ref)
    assert Path(photos.path(ref)).read_bytes() == JPEG


@pytest.mark.parametrize("data,mime,ext", [(PNG, "image/png", ".png"), (WEBP, "image/webp", ".webp")])
def test_png_and_webp_are_accepted(photos, data, mime, ext):
    assert photos.save(data, mime).endswith(ext)


def test_only_images_whose_bytes_match_their_type_are_accepted(photos):
    with pytest.raises(PhotoRejected):
        photos.save(b"%PDF-1.7 not an image", "application/pdf")
    with pytest.raises(PhotoRejected):
        photos.save(b"<html>not a jpeg</html>", "image/jpeg")
    with pytest.raises(PhotoRejected):
        photos.save(PNG, "image/jpeg")
    with pytest.raises(PhotoRejected):
        photos.save(b"", "image/jpeg")


def test_a_photo_over_the_limit_is_refused(photos):
    with pytest.raises(PhotoRejected):
        photos.save(JPEG + b"\x00" * MAX_PHOTO_BYTES, "image/jpeg")


@pytest.mark.parametrize("ref", ["../tdah.db", "/etc/passwd", "a/b.jpg", "x.jpg", "", "0" * 32 + ".exe"])
def test_a_ref_that_is_not_one_of_ours_never_names_a_file(photos, ref):
    assert not photos.exists(ref)
    assert photos.delete(ref) is False
    with pytest.raises(PhotoRejected):
        photos.path(ref)


def test_delete_removes_the_file(photos):
    ref = photos.save(JPEG, "image/jpeg")
    assert photos.delete(ref) is True
    assert not photos.exists(ref)
    assert photos.delete(ref) is False


def test_old_photos_no_drop_points_to_are_purged_and_the_others_kept(photos):
    kept = photos.save(JPEG, "image/jpeg")
    orphan = photos.save(JPEG, "image/jpeg")
    fresh = photos.save(JPEG, "image/jpeg")
    old = time.time() - 2 * 86400
    for ref in (kept, orphan):
        os.utime(photos.path(ref), (old, old))
    assert photos.purge_orphans(referenced={kept}, older_than_seconds=86400) == [orphan]
    assert photos.exists(kept) and photos.exists(fresh) and not photos.exists(orphan)
