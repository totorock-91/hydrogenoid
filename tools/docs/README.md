# Outils de documentation

Régénèrent les versions HTML et PDF des guides à partir des fichiers Markdown de `docs/`.

```sh
python3 -m venv /tmp/docs-venv && /tmp/docs-venv/bin/pip install markdown reportlab
/tmp/docs-venv/bin/python tools/docs/md2pdf.py docs/didacticiel-developpeur.md docs/didacticiel-developpeur.pdf \
  "Hydrogenoid — démarrer en 10 minutes (développeurs)" "Hydrogenoid — didacticiel développeur"
/tmp/docs-venv/bin/python tools/docs/md2html.py docs/guide-utilisateur.md Guide-utilisateur.html "Hydrogenoid — guide d'utilisation"
```

Le PDF utilise les polices Noto (`/usr/share/fonts/google-noto`, ou le dossier indiqué par la
variable `NOTO_DIR`).
