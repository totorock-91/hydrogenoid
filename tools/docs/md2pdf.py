"""Didacticiel ou guide Markdown -> PDF A4 (ReportLab), même style que les guides HTML.

Usage : python md2pdf.py source.md sortie.pdf "Titre du document" "Pied de page"
Dépendances : pip install reportlab ; polices Noto (Linux : paquet google-noto-sans, chemin
/usr/share/fonts/google-noto ou variable NOTO_DIR).

Constructions gérées : titres # et ##, paragraphes, listes « - », tableaux « | », blocs de code
```…```, et en ligne `code`, **gras**, [lien](url). Les caractères absents de Noto Sans (☰…)
passent par Noto Sans Symbols 2.
"""
import os
import re
import sys
from xml.sax.saxutils import escape

from reportlab.lib import colors
from reportlab.lib.enums import TA_LEFT
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle
from reportlab.lib.units import cm
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.pdfgen import canvas
from reportlab.platypus import (HRFlowable, KeepTogether, ListFlowable, ListItem, Paragraph,
                                Preformatted, SimpleDocTemplate, Spacer, Table, TableStyle)

NOTO = os.environ.get("NOTO_DIR", "/usr/share/fonts/google-noto") + "/"
pdfmetrics.registerFont(TTFont("Noto", NOTO + "NotoSans-Regular.ttf"))
pdfmetrics.registerFont(TTFont("Noto-Bold", NOTO + "NotoSans-Bold.ttf"))
pdfmetrics.registerFont(TTFont("Noto-Italic", NOTO + "NotoSans-Italic.ttf"))
pdfmetrics.registerFont(TTFont("Noto-BoldItalic", NOTO + "NotoSans-BoldItalic.ttf"))
pdfmetrics.registerFont(TTFont("NotoMono", NOTO + "NotoSansMono-Regular.ttf"))
pdfmetrics.registerFont(TTFont("NotoMono-Bold", NOTO + "NotoSansMono-Bold.ttf"))
pdfmetrics.registerFont(TTFont("NotoSym2", NOTO + "NotoSansSymbols2-Regular.ttf"))
pdfmetrics.registerFontFamily("Noto", normal="Noto", bold="Noto-Bold", italic="Noto-Italic", boldItalic="Noto-BoldItalic")
pdfmetrics.registerFontFamily("NotoMono", normal="NotoMono", bold="NotoMono-Bold", italic="NotoMono", boldItalic="NotoMono-Bold")

MAIN_CMAP = pdfmetrics.getFont("Noto").face.charToGlyph
SYM_CMAP = pdfmetrics.getFont("NotoSym2").face.charToGlyph

# Couleurs du thème d'Hydrogen (comme les guides HTML).
INK = colors.HexColor("#1d2129")
DARK = colors.HexColor("#3a3e48")
ACCENT = colors.HexColor("#ce961e")
BLUE = colors.HexColor("#436083")
CODE_BG = colors.HexColor("#eceef2")
GRID = colors.HexColor("#c9cdd5")
HEAD_BG = colors.HexColor("#e6e8ee")

base = ParagraphStyle("base", fontName="Noto", fontSize=10, leading=14.5, textColor=INK, alignment=TA_LEFT)
styles = {
    "title": ParagraphStyle("title", parent=base, fontName="Noto-Bold", fontSize=20, leading=25, textColor=DARK, spaceAfter=2),
    "h2": ParagraphStyle("h2", parent=base, fontName="Noto-Bold", fontSize=13.5, leading=18, textColor=DARK, spaceBefore=12, spaceAfter=2),
    "body": ParagraphStyle("body", parent=base, spaceAfter=6),
    "cell": ParagraphStyle("cell", parent=base, fontSize=9, leading=12.5),
    "cellhead": ParagraphStyle("cellhead", parent=base, fontName="Noto-Bold", fontSize=9, leading=12.5),
    "item": ParagraphStyle("item", parent=base, spaceAfter=2),
    "code": ParagraphStyle("code", parent=base, fontName="NotoMono", fontSize=7.6, leading=10.4, textColor=INK),
}

CODE_WIDTH = 100   # caractères par ligne à 7,6 pt dans 17 cm


def fallback(text: str) -> str:
    """Caractères absents de Noto Sans (☰…) : police de symboles."""
    out, run = [], []
    for ch in text:
        if ord(ch) in MAIN_CMAP or ch in "\n\t" or ord(ch) not in SYM_CMAP:
            if run:
                out.append('<font name="NotoSym2">' + "".join(run) + "</font>")
                run = []
            out.append(ch)
        else:
            run.append(ch)
    if run:
        out.append('<font name="NotoSym2">' + "".join(run) + "</font>")
    return "".join(out)


def inline(md: str) -> str:
    """Markdown en ligne -> balisage de Paragraph (code, gras, liens)."""
    out = []
    for part in re.split(r"(`[^`]+`)", md):
        if part.startswith("`") and part.endswith("`") and len(part) > 1:
            out.append(f'<font name="NotoMono" size="8.6" backColor="#eceef2">{fallback(escape(part[1:-1]))}</font>')
            continue
        t = escape(part)
        t = re.sub(r"\*\*(.+?)\*\*", r"<b>\1</b>", t)
        t = re.sub(r"\[([^\]]+)\]\(([^)]+)\)", r'<a href="\2" color="#436083">\1</a>', t)
        out.append(fallback(t))
    return "".join(out)


def fit_code(lines):
    """Lignes de commande trop longues : commentaire au-dessus, coupure après « && »."""
    out = []
    for line in lines:
        if len(line) > CODE_WIDTH and "  # " in line:
            command, comment = line.split("  # ", 1)
            out.append("# " + comment.strip())
            line = command.rstrip()
        if len(line) > CODE_WIDTH and " && " in line:
            pieces = line.split(" && ")
            for k, piece in enumerate(pieces):
                prefix = "" if k == 0 else "  "
                suffix = " && \\" if k < len(pieces) - 1 else ""
                out.append(prefix + piece + suffix)
            continue
        out.append(line)
    return out


def code_block(lines):
    pre = Preformatted("\n".join(fit_code(lines)), styles["code"], maxLineLength=CODE_WIDTH + 6, newLineChars="    ")
    box = Table([[pre]], colWidths=[17 * cm])
    box.setStyle(TableStyle([
        ("BACKGROUND", (0, 0), (-1, -1), CODE_BG),
        ("BOX", (0, 0), (-1, -1), 0.5, GRID),
        ("LEFTPADDING", (0, 0), (-1, -1), 7), ("RIGHTPADDING", (0, 0), (-1, -1), 7),
        ("TOPPADDING", (0, 0), (-1, -1), 5), ("BOTTOMPADDING", (0, 0), (-1, -1), 5),
    ]))
    return [box, Spacer(1, 6)]


def table_block(rows):
    cells = [[c.strip() for c in r.strip().strip("|").split("|")] for r in rows]
    header, body = cells[0], [r for r in cells[1:] if not set("".join(r)) <= set("-: ")]
    data = [[Paragraph(inline(c), styles["cellhead"]) for c in header]]
    data += [[Paragraph(inline(c), styles["cell"]) for c in r] for r in body]
    n = len(header)
    widths = {3: [3.6 * cm, 3.4 * cm, 10.0 * cm]}.get(n, [17 * cm / n] * n)
    t = Table(data, colWidths=widths, repeatRows=1)
    t.setStyle(TableStyle([
        ("GRID", (0, 0), (-1, -1), 0.5, GRID),
        ("BACKGROUND", (0, 0), (-1, 0), HEAD_BG),
        ("VALIGN", (0, 0), (-1, -1), "TOP"),
        ("LEFTPADDING", (0, 0), (-1, -1), 5), ("RIGHTPADDING", (0, 0), (-1, -1), 5),
        ("TOPPADDING", (0, 0), (-1, -1), 3), ("BOTTOMPADDING", (0, 0), (-1, -1), 4),
    ]))
    return [t, Spacer(1, 8)]


def list_block(items):
    flow = [ListItem(Paragraph(inline(i), styles["item"]), leftIndent=12, value="•") for i in items]
    return [ListFlowable(flow, bulletType="bullet", start="•", leftIndent=12, bulletFontName="Noto", bulletFontSize=9), Spacer(1, 4)]


def parse(md: str):
    story, para, items = [], [], []
    lines = md.splitlines()
    first_h1 = True
    i = 0

    def flush_para():
        nonlocal para
        if para:
            story.append(Paragraph(inline(" ".join(s.strip() for s in para)), styles["body"]))
            para = []

    def flush_items():
        nonlocal items
        if items:
            story.extend(list_block(items))
            items = []

    while i < len(lines):
        line = lines[i]
        if line.startswith("```"):
            flush_para(); flush_items()
            block = []
            i += 1
            while i < len(lines) and not lines[i].startswith("```"):
                block.append(lines[i])
                i += 1
            story.extend(code_block(block))
        elif line.startswith("# "):
            flush_para(); flush_items()
            story.append(Paragraph(inline(line[2:].strip()), styles["title"]))
            if first_h1:
                story.append(HRFlowable(width="100%", thickness=2.2, color=ACCENT, spaceBefore=2, spaceAfter=8))
                first_h1 = False
        elif line.startswith("## "):
            flush_para(); flush_items()
            story.append(KeepTogether([
                Paragraph(inline(line[3:].strip()), styles["h2"]),
                HRFlowable(width="100%", thickness=0.6, color=GRID, spaceBefore=1, spaceAfter=5),
            ]))
        elif line.startswith("|"):
            flush_para(); flush_items()
            rows = []
            while i < len(lines) and lines[i].startswith("|"):
                rows.append(lines[i])
                i += 1
            story.extend(table_block(rows))
            continue
        elif line.startswith("- "):
            flush_para()
            items.append(line[2:].strip())
        elif line.startswith("  ") and items and line.strip():
            items[-1] += " " + line.strip()   # suite d'un élément de liste
        elif not line.strip():
            flush_para(); flush_items()
        else:
            flush_items()
            para.append(line)
        i += 1
    flush_para(); flush_items()
    return story


class NumberedCanvas(canvas.Canvas):
    """Pied de page « titre — page n / total » (deux passes)."""

    footer = ""

    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self._pages = []

    def showPage(self):
        self._pages.append(dict(self.__dict__))
        self._startPage()

    def save(self):
        total = len(self._pages)
        for state in self._pages:
            self.__dict__.update(state)
            self.setFont("Noto", 8)
            self.setFillColor(colors.HexColor("#6b7080"))
            self.drawString(2 * cm, 1.2 * cm, self.footer)
            self.drawRightString(A4[0] - 2 * cm, 1.2 * cm, f"page {self._pageNumber} / {total}")
            self.setStrokeColor(GRID)
            self.setLineWidth(0.5)
            self.line(2 * cm, 1.55 * cm, A4[0] - 2 * cm, 1.55 * cm)
            super().showPage()
        super().save()


def main():
    src, dst, title, footer = sys.argv[1:5]
    story = parse(open(src, encoding="utf-8").read())
    NumberedCanvas.footer = footer
    doc = SimpleDocTemplate(
        dst, pagesize=A4, leftMargin=2 * cm, rightMargin=2 * cm, topMargin=1.8 * cm, bottomMargin=2.2 * cm,
        title=title, author="Projet Hydrogenoid", subject="Documentation de Hydrogenoid",
        creator="Hydrogenoid — tools/docs/md2pdf.py", keywords="Hydrogenoid, Hydrogen, Kotlin, C++, Android",
    )
    doc.build(story, canvasmaker=NumberedCanvas)
    print("écrit :", dst)


if __name__ == "__main__":
    main()
