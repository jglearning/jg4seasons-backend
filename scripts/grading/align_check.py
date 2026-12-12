"""답안지 사진을 교재 원본 쪽에 맞춰 겹치고, 답 칸 밑줄이 얼마나 맞는지 잰다(ADR 0051).

교재 PDF와 사진은 저장소에 넣지 않는다. 입력·출력 폴더는 저장소 밖에 둔다.

    python -I -X utf8 scripts/grading/align_check.py <교재 PDF> <사진 표 TSV> <출력 폴더> [--overlay]

사진 표 TSV(머리 행 `photo	page`): 사진 경로(표 파일 기준 상대 경로 가능)와 교재에 인쇄된 쪽 번호.
"""
from __future__ import annotations

import argparse
import csv
import sys
import time
from dataclasses import dataclass
from pathlib import Path

import cv2
import numpy as np
import pypdfium2 as pdfium
from scipy.interpolate import RBFInterpolator
from scipy.spatial import cKDTree

REF_WIDTH = 1200        # 원본 쪽을 그리는 너비(px). 답 칸 한 줄 간격이 약 60px
PHOTO_MAX_SIDE = 2000   # 사진 긴 변을 이 크기로 줄여 특징점을 찾는다
SIFT_FEATURES = 8000
RATIO = 0.75            # 가장 비슷한 후보가 두 번째 후보보다 이만큼 확실할 때만 짝으로
RANSAC_PX = 4.0
MAX_RESIDUAL_PX = 90    # 한 번 보정 뒤 이보다 크게 어긋난 짝은 버린다
NEIGHBOURS = 8
CONSISTENT_PX = 6       # 이웃 짝들의 어긋남(중앙값)과 이만큼 안에서 같아야 남긴다
FIT_SHARE = 0.7         # 구역별 보정을 만드는 데 쓰는 짝의 몫. 나머지로 보정이 맞는지 확인
FIT_MAX = 900
GRID_STEP = 40
RULE_MIN_WIDTH = 80     # 원본에서 이보다 긴 가로줄을 답 칸 밑줄로 본다
RULE_SEARCH_PX = 25
RULE_HIT_PX = 7
RULE_MIN_CONTRAST = 12


@dataclass
class Result:
    photo: str
    page: int
    matches: int = 0
    kept: int = 0
    rules: int = 0
    hit_global: float = float("nan")
    hit_local: float = float("nan")
    holdout_median: float = float("nan")
    holdout_p90: float = float("nan")
    seconds: float = 0.0
    note: str = ""


def render_page(doc: pdfium.PdfDocument, printed_page: int, page_offset: int) -> np.ndarray:
    page = doc[printed_page + page_offset]
    image = page.render(scale=REF_WIDTH / page.get_width()).to_pil().convert("RGB")
    return np.array(image)[..., ::-1].copy()


def find_rules(gray: np.ndarray) -> list[tuple[int, int, int]]:
    """원본 쪽에서 답 칸 밑줄 (x, y, 너비)을 찾는다."""
    dark = (gray < 140).astype(np.uint8) * 255
    kernel = cv2.getStructuringElement(cv2.MORPH_RECT, (RULE_MIN_WIDTH, 1))
    lines = cv2.morphologyEx(dark, cv2.MORPH_OPEN, kernel)
    _, _, stats, _ = cv2.connectedComponentsWithStats(lines)
    return [(x, y + h // 2, w) for x, y, w, h, _ in stats[1:] if h <= 4 and w >= RULE_MIN_WIDTH]


def rule_offsets(warped_gray: np.ndarray, rules: list[tuple[int, int, int]]) -> np.ndarray:
    """정렬된 사진에서 각 밑줄이 원본 자리에서 세로로 몇 px 떨어져 있는지. 못 찾으면 nan."""
    height = warped_gray.shape[0]
    offsets = np.full(len(rules), np.nan)
    for i, (x, y, w) in enumerate(rules):
        top, bottom = y - RULE_SEARCH_PX, y + RULE_SEARCH_PX + 1
        if top < 0 or bottom > height:
            continue
        profile = warped_gray[top:bottom, x + 5:x + w - 5].mean(axis=1)
        if profile.max() - profile.min() < RULE_MIN_CONTRAST:
            continue
        offsets[i] = int(profile.argmin()) - RULE_SEARCH_PX
    return offsets


def hit_rate(offsets: np.ndarray) -> float:
    """밑줄 중 원본 자리에서 RULE_HIT_PX 안에 놓인 비율. 못 찾은 밑줄은 빗나간 것으로 센다."""
    if len(offsets) == 0:
        return float("nan")
    return float((np.abs(offsets) <= RULE_HIT_PX).sum() / len(offsets))


def align(photo: np.ndarray, ref: np.ndarray, sift, rules, result: Result, rng) -> tuple[np.ndarray, np.ndarray] | None:
    scale = PHOTO_MAX_SIDE / max(photo.shape[:2])
    if scale < 1:
        photo = cv2.resize(photo, None, fx=scale, fy=scale, interpolation=cv2.INTER_AREA)
    photo_gray = cv2.cvtColor(photo, cv2.COLOR_BGR2GRAY)
    ref_gray = cv2.cvtColor(ref, cv2.COLOR_BGR2GRAY)
    key_photo, desc_photo = sift.detectAndCompute(photo_gray, None)
    key_ref, desc_ref = sift.detectAndCompute(ref_gray, None)
    if desc_photo is None or desc_ref is None:
        result.note = "특징점 없음"
        return None
    pairs = cv2.BFMatcher().knnMatch(desc_photo, desc_ref, k=2)
    good = [p[0] for p in pairs if len(p) == 2 and p[0].distance < RATIO * p[1].distance]
    result.matches = len(good)
    if len(good) < 8:
        result.note = "짝 부족"
        return None
    src = np.float32([key_photo[m.queryIdx].pt for m in good])
    dst = np.float32([key_ref[m.trainIdx].pt for m in good])
    homography, _ = cv2.findHomography(src, dst, cv2.RANSAC, RANSAC_PX)
    if homography is None:
        result.note = "한 번 보정 실패"
        return None

    height, width = ref.shape[:2]
    warped_global = cv2.warpPerspective(photo, homography, (width, height), borderValue=(255, 255, 255))
    result.rules = len(rules)
    result.hit_global = hit_rate(rule_offsets(cv2.cvtColor(warped_global, cv2.COLOR_BGR2GRAY), rules))

    # 한 번 보정 뒤에도 남는 어긋남 가운데, 이웃과 방향이 같은 것만 종이가 휜 흔적으로 본다
    projected = cv2.perspectiveTransform(src.reshape(-1, 1, 2), homography).reshape(-1, 2)
    residual = dst - projected
    near = np.where(np.linalg.norm(residual, axis=1) < MAX_RESIDUAL_PX)[0]
    if len(near) <= NEIGHBOURS:
        result.note = "구역별 보정에 쓸 짝 부족"
        return warped_global, warped_global
    _, idx = cKDTree(dst[near]).query(dst[near], k=NEIGHBOURS + 1)
    neighbour_median = np.median(residual[near][idx[:, 1:]], axis=1)
    kept = near[np.linalg.norm(residual[near] - neighbour_median, axis=1) < CONSISTENT_PX]
    result.kept = len(kept)
    if len(kept) < 20:
        result.note = "구역별 보정에 쓸 짝 부족"
        return warped_global, warped_global

    order = rng.permutation(kept)
    n_fit = min(int(len(order) * FIT_SHARE), FIT_MAX)
    fit, holdout = order[:n_fit], order[n_fit:]
    rbf = RBFInterpolator(dst[fit].astype(np.float64), residual[fit].astype(np.float64),
                          kernel="thin_plate_spline", smoothing=len(fit) * 2.0)
    if len(holdout):
        error = np.linalg.norm(rbf(dst[holdout].astype(np.float64)) - residual[holdout], axis=1)
        result.holdout_median = float(np.median(error))
        result.holdout_p90 = float(np.percentile(error, 90))

    grid_y, grid_x = np.mgrid[0:height + GRID_STEP:GRID_STEP, 0:width + GRID_STEP:GRID_STEP]
    shift = rbf(np.column_stack([grid_x.ravel(), grid_y.ravel()]).astype(np.float64))
    shift = np.clip(shift, -MAX_RESIDUAL_PX, MAX_RESIDUAL_PX).reshape(grid_y.shape + (2,)).astype(np.float32)
    full = cv2.resize(shift, (grid_x.shape[1] * GRID_STEP, grid_y.shape[0] * GRID_STEP),
                      interpolation=cv2.INTER_CUBIC)[:height, :width]
    map_y, map_x = np.mgrid[0:height, 0:width].astype(np.float32)
    warped_local = cv2.remap(warped_global, map_x - full[..., 0], map_y - full[..., 1],
                             cv2.INTER_LINEAR, borderValue=(255, 255, 255))
    result.hit_local = hit_rate(rule_offsets(cv2.cvtColor(warped_local, cv2.COLOR_BGR2GRAY), rules))
    return warped_global, warped_local


def overlay(ref: np.ndarray, warped: np.ndarray) -> np.ndarray:
    """원본은 붉은색, 사진은 청록색으로 겹친다. 맞으면 검게 보인다."""
    ref_gray = cv2.cvtColor(ref, cv2.COLOR_BGR2GRAY)
    warped_gray = cv2.cvtColor(warped, cv2.COLOR_BGR2GRAY)
    return cv2.merge([warped_gray, warped_gray, ref_gray])


def read_table(path: Path) -> list[tuple[Path, int]]:
    rows = []
    with path.open(encoding="utf-8-sig", newline="") as f:
        for row in csv.DictReader(f, delimiter="\t"):
            photo = Path(row["photo"])
            rows.append((photo if photo.is_absolute() else path.parent / photo, int(row["page"])))
    return rows


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("pdf", type=Path)
    parser.add_argument("table", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--page-offset", type=int, default=1,
                        help="인쇄된 쪽 번호 + 이 값 = PDF 쪽 순서(0부터). 기본 1")
    parser.add_argument("--overlay", action="store_true", help="겹친 그림을 출력 폴더에 저장")
    parser.add_argument("--seed", type=int, default=0)
    args = parser.parse_args(argv)

    args.out.mkdir(parents=True, exist_ok=True)
    doc = pdfium.PdfDocument(str(args.pdf))
    sift = cv2.SIFT_create(SIFT_FEATURES)
    rng = np.random.default_rng(args.seed)
    refs: dict[int, tuple[np.ndarray, list]] = {}
    results: list[Result] = []
    for photo_path, page in read_table(args.table):
        result = Result(photo=photo_path.name, page=page)
        started = time.perf_counter()
        photo = cv2.imdecode(np.fromfile(str(photo_path), dtype=np.uint8), cv2.IMREAD_COLOR)
        if photo is None:
            result.note = "사진을 열 수 없음"
        else:
            if page not in refs:
                ref = render_page(doc, page, args.page_offset)
                refs[page] = (ref, find_rules(cv2.cvtColor(ref, cv2.COLOR_BGR2GRAY)))
            ref, rules = refs[page]
            warped = align(photo, ref, sift, rules, result, rng)
            if warped is not None and args.overlay:
                for name, image in zip(("global", "local"), warped):
                    ok, data = cv2.imencode(".jpg", overlay(ref, image), [cv2.IMWRITE_JPEG_QUALITY, 80])
                    if ok:
                        data.tofile(str(args.out / f"{photo_path.stem}_p{page}_{name}.jpg"))
        result.seconds = time.perf_counter() - started
        results.append(result)
        print(f"{result.photo}\tp{result.page}\t짝 {result.matches}\t남긴 짝 {result.kept}\t"
              f"밑줄 적중 {result.hit_global:.0%} → {result.hit_local:.0%}\t{result.seconds:.1f}s\t{result.note}")

    with (args.out / "align_check.csv").open("w", encoding="utf-8", newline="") as f:
        writer = csv.writer(f)
        writer.writerow(["photo", "page", "matches", "kept", "rules", "hit_global", "hit_local",
                         "holdout_median_px", "holdout_p90_px", "seconds", "note"])
        for r in results:
            writer.writerow([r.photo, r.page, r.matches, r.kept, r.rules, f"{r.hit_global:.3f}",
                             f"{r.hit_local:.3f}", f"{r.holdout_median:.2f}", f"{r.holdout_p90:.2f}",
                             f"{r.seconds:.2f}", r.note])
    return 0


if __name__ == "__main__":
    sys.exit(main())
