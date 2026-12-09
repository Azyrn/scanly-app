#!/usr/bin/env python3
"""Builds res/font/google_sans_*.ttf, the app's UI typeface, from the Google Sans variable font.

minSdk 24 cannot set font variations from Compose, so each weight is a static instance:
  - Text cut (opsz 17: larger x-height, looser spacing) for small titles, body and labels: 400/500/600/700;
  - Display cut (opsz 18, narrower) for display, headline and titleLarge: 600/700.
Only Latin, Greek, Cyrillic and symbols are kept: the full font is 2 MB a weight. Everything else falls
back to the system font on purpose: Google Sans Devanagari is 3-6% wider than the system's, so Hindi would
outgrow the layout its strings were fitted to, and the Arabic UI keeps its own Naskh files
(make_arabic_ui_font.py).

    python3 scripts/make_google_sans_fonts.py "GoogleSans[GRAD,opsz,wght].ttf"
    (source: github.com/google/fonts, ofl/googlesans; needs fonttools)
"""
import sys
from pathlib import Path

from fontTools import subset
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer

OUT = Path(__file__).resolve().parent.parent / "app/src/main/res/font"
UNICODES = (
    "U+0000-024F,U+0250-02FF,U+0300-036F,U+0370-03FF,U+0400-052F,U+1C80-1C8F,"
    "U+1E00-1FFF,U+2000-22FF,U+2300-23FF,U+2460-24FF,U+2500-25FF,U+2600-26FF,U+2DE0-2DFF,U+A640-A69F,"
    "U+A720-A7FF,U+FB00-FB06,U+FEFF,U+FFFD"
)
CUTS = {"text": (17, (400, 500, 600, 700)), "display": (18, (600, 700))}
NAMES = {400: "regular", 500: "medium", 600: "semibold", 700: "bold"}


def subset_font(font: TTFont, hinting: bool) -> None:
    options = subset.Options()
    options.layout_features = ["*"]
    options.name_IDs = ["*"]
    options.hinting = hinting
    subsetter = subset.Subsetter(options)
    subsetter.populate(unicodes=subset.parse_unicodes(UNICODES))
    subsetter.subset(font)


# Subsetting the variable font first: instancing all 8k glyphs takes a minute a weight.
source = TTFont(sys.argv[1])
subset_font(source, hinting=True)
for cut, (opsz, weights) in CUTS.items():
    for weight in weights:
        font = instancer.instantiateVariableFont(source, {"wght": weight, "opsz": opsz, "GRAD": 0})
        subset_font(font, hinting=False)  # drops glyphs only the other instances reach
        path = OUT / f"google_sans_{cut}_{NAMES[weight]}.ttf"
        font.save(path)
        print(path.name, path.stat().st_size)
