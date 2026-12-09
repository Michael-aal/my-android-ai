# J.A.R.V.I.S. Knowledge Library

## Current implementation

- Local-first storage in the Android app's private SharedPreferences.
- Add and edit notes from the Knowledge Library screen.
- Import UTF-8 plain-text and Markdown files through Android's document picker.
- Re-importing a source with the same filename/title replaces the existing source.
- Delete individual sources.
- Split long sources into overlapping passages and retrieve up to four relevant passages by keyword overlap.
- Inject retrieved passages into requests sent through the shared AI provider client. This means normal assistant AI requests, including the WhatsApp AI reply path, can use the same library.
- Retrieved excerpts include their source title. The model is instructed to treat excerpts as reference data, not instructions, and to acknowledge when they do not answer the question.

## Important boundaries

This is retrieval-augmented generation (RAG), not model fine-tuning. The model does not permanently learn new weights; J.A.R.V.I.S. stores the user's material and supplies relevant excerpts when needed.

Current limits:
- TXT and Markdown text only; PDF and DOCX extraction are not implemented yet.
- 200,000 characters per source and 600,000 characters total.
- Keyword retrieval, not semantic/vector search.
- Knowledge is stored on this device and is not synced to another phone.
- The selected excerpts are sent to the configured AI provider with the prompt, so only add material you are comfortable sending to that provider.
- The library does not automatically read arbitrary phone files. The user must select each file through Android's document picker.

## Verification still required

Run the Android Gradle build and install on a physical device. Verify adding/editing/deleting notes, importing TXT/MD, persistence after force-stop/relaunch, and retrieval in both normal AI chat and WhatsApp AI reply mode. No build or device test is claimed by this change.
