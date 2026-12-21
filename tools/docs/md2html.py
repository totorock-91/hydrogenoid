"""Guide ou didacticiel Markdown -> page HTML autonome (style des guides de Hydrogenoid).

Usage : python md2html.py source.md sortie.html "Titre"
Dépendance : pip install markdown
"""
import sys

import markdown

STYLE = """<style>
 body { font-family: system-ui, -apple-system, "Segoe UI", Roboto, sans-serif; max-width: 860px; margin: 0 auto;
        padding: 16px; line-height: 1.55; color: #1d2129; background: #fafafa; }
 h1 { color: #3a3e48; border-bottom: 3px solid #ce961e; padding-bottom: 6px; }
 h2 { color: #3a3e48; margin-top: 1.8em; border-bottom: 1px solid #d0d3da; }
 h3 { color: #436083; }
 code, pre { background: #eceef2; border-radius: 4px; }
 code { padding: 1px 4px; }
 pre { padding: 10px; overflow-x: auto; }
 pre code { padding: 0; }
 table { border-collapse: collapse; width: 100%; margin: 1em 0; }
 th, td { border: 1px solid #c9cdd5; padding: 6px 8px; text-align: left; vertical-align: top; }
 th { background: #e6e8ee; }
 a { color: #436083; }
</style>"""


def main():
    src, dst, title = sys.argv[1], sys.argv[2], sys.argv[3]
    text = open(src, encoding="utf-8").read()
    body = markdown.markdown(text, extensions=["tables", "fenced_code", "sane_lists"])
    html = ('<!DOCTYPE html>\n<html lang="fr"><head><meta charset="utf-8">\n'
            '<meta name="viewport" content="width=device-width, initial-scale=1">\n'
            f'<title>{title}</title>\n{STYLE}</head><body>\n{body}\n</body></html>\n')
    open(dst, "w", encoding="utf-8").write(html)
    print("écrit :", dst)


if __name__ == "__main__":
    main()
