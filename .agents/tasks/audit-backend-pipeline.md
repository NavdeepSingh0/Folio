# Audit: Folio backend document + LLM generation pipeline

Scope: `Backend/app/services`, `config`, `prompts`, `renderers`, `models` (excluding `database.py`/`job.py`). Read-only review. Line numbers are 1-based against the current working tree.
Legend: **[V]** = verified by reading code / venv listing; **[I]** = inferred (behaviour depends on runtime/LLM/API and was not executed).

## Summary answer

1. **The StudyForge pipeline described in `PIPELINE_DECISIONS.md` is not live, and as written it can't run.** `app/main.py:27-29` mounts only `library`, `upload` and `auth`. Nothing reaches Planner → Generator → Renderer → RevisionEngine, embeddings search, revision tools or the study assistant. The routers that would (`generation.py`, `generate.py`, `study.py`, `revision.py`, `projects.py`, `hierarchy.py`, `chat.py`, `status.py`, `settings.py`) import SQLite-era helpers (`save_project`, `get_project`, `cache_learning_object`, `get_projects`, `get_chapters`, `DB_PATH`, ...). Those helpers no longer exist in `models/database.py`, which is now a 28-line SQLAlchemy/Postgres module. Mounting any of these routers fails at import time. **[V]** The frontend still calls `http://localhost:8000/api/study/search` (`Frontend/src/components/Sidebar.tsx:126`). That route is unmounted and also doesn't match the router's `/study` prefix, so it 404s. **[V]**
2. **The only live AI path is `upload.py` → `document_parser.py` → `ai_pipeline.py`.** It uses the legacy `google-generativeai` SDK with the hard-coded model `gemini-1.5-flash`, and it swallows every error. Gemini 1.5 Flash was scheduled for shutdown on 2025-09-24 ([Google forum](https://discuss.ai.google.dev/t/gemini-1-5-flash-retirement-date/83258)). So in practice every upload probably ends up `status="complete"` with zero facts and no error shown. **[V code / I runtime]**
3. **There is no Ollama anywhere in the code**, even though the brief and `PIPELINE_DECISIONS.md` say there is. Every LLM call goes to Gemini (`google-genai`) or OpenRouter. `gemini_service.py:68,118` quietly remaps `"qwen3"` to `gemini-2.5-flash`. `langchain_ollama` is installed in the venv but nothing imports it. **[V]**
4. The dormant pipeline also has real logic bugs that would hit as soon as it's revived:
   - The output token budgets are tiny and Gemini 2.5 thinking tokens count against them, so responses come back truncated or empty.
   - One bad field invalidates the entire generation batch.
   - Streamed output is corrupted by a per-chunk `.strip()`.
   - Slide classification drops real content slides.
   - Cache keys ignore model and prompt version.
   - Prompt logic for revision sheets, mind maps, flashcards and MCQs is implemented three or four times over.

## Live vs dead modules

| Area | Module | Status | Evidence |
|---|---|---|---|
| LLM client | `services/ai_pipeline.py` | **LIVE** (upload facts) | imported by `api/upload.py:9`; legacy SDK, `gemini-1.5-flash` (line 12) |
| LLM client | `services/gemini_service.py` | dormant | used only by unmounted routers / pipeline services |
| LLM client | `api/chat.py` (inline `genai.GenerativeModel('gemini-1.5-pro')`, line 20) | dead (unmounted) | a third client |
| LLM client | `services/llm_service.py` | dead + broken | only via `generation_engine.LegacyEngine`; `{max_words}` KeyError (see M8) |
| Doc parsing | `services/document_parser.py` | **LIVE** | `api/upload.py:8` |
| Doc parsing | `services/document_structure_service.py` | dormant | via `parsers.py` and `api/generate.py` |
| Doc parsing | `services/parsers.py` | dormant | 13-line pass-through wrapper over `document_structure_service` |
| Doc parsing | `services/pdf_service.py` | **orphan** | no importers anywhere |
| JSON parsing | `utils/parser.py` | dormant | LLM response parser; the name collides with "parsers" |
| Generation | `services/generation_service.py` | dormant | used by `api/generation.py` and `generation_engine.py` |
| Generation | `services/generation_engine.py` | dead + broken | imports missing `app.services.renderer` (line 13) and missing DB helpers (line 16) |
| Capabilities | `services/capability_resolver.py` + `educational_signal_builder.py` | dormant | used by `api/generation.py` |
| Capabilities | `services/capability_mapper.py` | dead + broken | imports `EducationalAnalysis` from `models/folio.py` (line 2); the class lives in `document_profile.py` |
| Renderers | `renderers/*` | dormant | used by `api/generation.py` and `revision_engine.py` |
| Renderers | `services/renderer.py` | **deleted** | still imported by `generation_engine.py:13` and `benchmark/{diagnostic_pipeline,minimal_test,test_renderer,run_phase5}.py` |
| Models | `models/schema.py` (ORM), `models/pydantic_schemas.py` (API DTOs) | **LIVE** | `main.py`, `library.py`, `upload.py` |
| Models | `models/folio.py`, `document_profile.py`, `revision.py`, `advanced_practice.py`, `educational_signals.py` | dormant | pipeline-only domain models |
| Other | `context_service.py`, `revision_service.py`, `study_assistant_service.py`, `embeddings_service.py`, `job_service.py`, `chunking_service.py`, `preprocessing_service.py`, `prompt_service.py` | dormant / dead | reached only from unmounted routers |

`schema.py`, `pydantic_schemas.py` and `folio.py` aren't duplicates. They're three layers (ORM, API DTOs, pipeline domain) belonging to two different apps that were merged into one tree.

Environment drift **[V]**:
- `requirements.txt` pins `google-genai==0.8.0` and `json-repair==0.30.0`, but the venv has 2.10.0 and 0.61.1.
- The venv is missing `google-generativeai`, `supabase` and `python-dotenv`, all of which the live path imports (`ai_pipeline.py:3`, `utils/supabase_client.py`, `database.py:4`). This venv cannot start `app.main` as-is.
- `openai` (needed by `gemini_service._build_openrouter_client`) and `python-docx` (needed by `document_parser`) are not in `requirements.txt`.

---

## High

### H1. The whole generation pipeline is unmounted and fails at import time [V]
- `app/main.py:6-8,27-29` includes only three routers.
- The pipeline routers import functions that `models/database.py` doesn't define:
  - `api/generation.py:21`: `save_project, get_project, update_project, update_cached_learning_object, cache_learning_object`
  - `services/context_service.py:1`: `get_projects, get_project, get_chapters, get_units`
  - `services/generation_engine.py:16`
- Other broken references: `generation_engine.py:13` imports the deleted `app.services.renderer`. `api/generation.py:110` imports `TopicConcept`, which doesn't exist in `folio.py` (the class is `ConceptOutline`), so the "zero concepts" failsafe would crash.
- **Failure scenario:** a developer adds `app.include_router(generation_router)` and the app won't boot (`ImportError`). The frontend's semantic search already 404s today.
- **Better approach:** make an explicit product decision.
  - If StudyForge is the product: port the persistence helpers to SQLAlchemy repositories on the existing `schema.py` models (add `Project` and `LearningObjectCache` tables) and mount the routers.
  - If not: delete the dormant tree so nobody "fixes" dead code.

  Either way, add a smoke test that imports every module under `app/` (`python -c "import pkgutil, importlib, app; [importlib.import_module(m.name) for m in pkgutil.walk_packages(app.__path__, 'app.')]"`) so breakage like this fails CI.

### H2. The live fact-extraction path fails silently on a retired model and writes mock data [V code / I runtime]
`services/ai_pipeline.py`:
- Line 12 builds `genai.GenerativeModel('gemini-1.5-flash')` at import time (shut down, per the link above).
- Lines 65-72 catch `Exception`, `print`, and return `[]`.
- `api/upload.py:24-34` then sets `db_file.status = "complete"` regardless.
- With no key, lines 45-48 return a fake `{"concept": "Mock Concept", "description": "No API key found"}`, which is inserted into the real `facts` table.
- Line 69 uses plain `json.loads` on text with fences stripped. There's no JSON mode and no repair step, unlike everywhere else.
- Line 61 puts `# Truncated for token limit...` inside the f-string, so that comment text is sent to the model.
- **Failure scenario:** a user uploads a PDF. Gemini returns 404 "model not found". The file shows as complete with no facts, and the logs hold a bare `print`.
- **Better approach:** route this through the single gateway (H3) on a configured model. Use JSON mode with a schema. On failure set `status="failed"` with a reason. Never persist mock rows.

  ```python
  # one place
  resp = client.models.generate_content(
      model=settings.FACTS_MODEL, contents=prompt,
      config=types.GenerateContentConfig(
          response_mime_type="application/json",
          response_schema=list[FactOut],          # pydantic model
          max_output_tokens=4096,
          thinking_config=types.ThinkingConfig(thinking_budget=0)))
  facts = resp.parsed or raise_llm_error(resp)
  ```

### H3. Three LLM clients, hard-coded model names, no retries, timeouts or JSON mode [V]
- **Clients:** `ai_pipeline.py` (legacy SDK), `api/chat.py:16-20` (legacy SDK, `gemini-1.5-pro`), `gemini_service.py` (new SDK plus OpenRouter).
- **Model names** are hard-coded as `"gemini-1.5"` defaults in `generation_service.py:19`, `planning_service.py:11`, `advanced_practice_service.py:18`, `llm_service.py:13`, `study_assistant_service.py:162`, and API request models (`study.py:23`, `revision.py:18`, `generate.py:22`, `settings.py:11`). The value is then remapped by a magic list at `gemini_service.py:68,118` that includes `"qwen3"` and the non-existent `"gemini-3.1-pro"`.
- **OpenRouter routing** depends on `"/" in model_name` (lines 51, 97).
- **Robustness:** a grep for `tenacity|retry|timeout|response_mime_type|response_schema|thinking` in `app/` returns nothing. `tenacity` is in requirements but unused. `generate_json` (lines 136-150) is just `generate_text` and never enables JSON mode.
- **Failure scenario:** a transient 429/503 from Gemini fails the whole job with no retry. The OpenAI client's default 600 s timeout can hang a background thread for 10 minutes.
- **Better approach:** one `llm/gateway.py` with:
  - `Settings` (pydantic-settings) for model ids per task (`PLANNER_MODEL`, `GENERATOR_MODEL`, `EMBED_MODEL`), loaded from `.env`
  - one cached client
  - `tenacity` retry on 429/5xx with jitter
  - an explicit timeout
  - `generate_structured(prompt, schema: type[BaseModel])` using `response_schema`
  - `stream_text(...)`

  Validate the model id against an allow-list at the API boundary instead of silently remapping it.

### H4. Output token budgets are far too small, and thinking tokens consume them [V code / I runtime]
- **Generator:** `generation_service.py:128-133` asks for every topic of the whole document in one call with `max_output_tokens=2048`. Per topic, `config/educational_policy.py` targets about 35+120+80+30+40+40 words plus steps, code, tables and takeaways. That's roughly 700-1,100 output tokens, so 2048 fits about 2 topics.
- **Planner:** `planning_service.py:69-74` uses 1024 tokens.
- **Advanced practice:** `advanced_practice_service.py:25` uses 2048 tokens.
- **Legacy notes:** `llm_service.py:36` uses `len(chunk)//8`, which is about 312 tokens for a 2,500-char chunk.
- **Thinking tokens:** on `gemini-2.5-flash` (the default, `gemini_service.py:9`), thinking is on by default and those tokens count against `max_output_tokens`. That can produce empty or `None` responses ([python-genai #782](https://github.com/googleapis/python-genai/issues/782), [#626](https://github.com/googleapis/python-genai/issues/626)).
- **Crash on `None`:** `_clean_response(response.text)` (line 84) calls `.strip()` on `None`, which raises `AttributeError`.
- **Failure scenario:**
  1. A 30-slide deck produces 6 topics.
  2. The JSON is cut off mid-topic-3.
  3. `utils/parser.py:43-46` trims to the last `}` and `json_repair` closes the structure.
  4. The job "succeeds" with 2-3 topics and the rest of the lecture silently disappears.
  5. Or the planner gets `None`, raises, and falls back to the single generic `"Core Concepts"` topic (`planning_service.py:86-91`). The job still reports COMPLETED.
- **Better approach:**
  - Generate per topic, or in batches sized to a token estimate, possibly in parallel.
  - Set `thinking_budget=0` (or a fixed small budget) together with an output cap sized from the requested capabilities.
  - Check `finish_reason == MAX_TOKENS` and retry or split instead of "repairing" truncated JSON.
  - Make the planner fallback a visible warning on the job, not silent success.

### H5. One malformed field discards every generated topic [V]
`utils/parser.py:66-108` wraps the whole loop in a single `try` and returns `success=False, learning_objects=[]` on the first `ValidationError`. `LearningObject` (`models/folio.py:47-63`) types `comparison_table`, `common_mistakes`, `example` and the others as `Optional[str]`, and pydantic v2 does not coerce `list`/`dict` to `str`. `PIPELINE_DECISIONS.md` itself says comparison tables use a structured `headers`/`rows` dict, which contradicts the model. `definition: str` also fails when the LLM sends `null` (`item.get("definition", "")` returns `None` when the key is present).
- **Failure scenario:** the LLM returns `"common_mistakes": ["a", "b"]` for topic 4 of 5. `api/generation.py:153-159` fails the entire job ("Failed to generate educational content"), even though four topics were fine.
- **Better approach:** validate each item, coerce common shapes, and keep the good ones.
  ```python
  class LOOut(BaseModel):
      model_config = ConfigDict(extra="ignore")
      @field_validator("common_mistakes", "example", "exam_tip", mode="before")
      @classmethod
      def join_list(cls, v): return "\n".join(map(str, v)) if isinstance(v, list) else v
      @field_validator("comparison_table", mode="before")
      @classmethod
      def table(cls, v): return dict_to_md_table(v) if isinstance(v, (dict, list)) else v
  ok, bad = [], []
  for item in items:
      try: ok.append(LOOut.model_validate(item))
      except ValidationError as e: bad.append((item.get("title"), e))
  ```
  Better still, pass `response_schema` (H3) so the model is constrained to the schema in the first place.

### H6. Streaming output is corrupted by a per-chunk `_clean_response` [V]
`gemini_service.py:131` runs `yield _clean_response(response.text)` on every streamed chunk. That function (lines 30-37) calls `.strip()`, cuts a leading ```` ```json ````, cuts a trailing ```` ``` ````, and applies a `<think>` regex that can't match across chunk boundaries. It also crashes on `None` chunks. The OpenRouter branch (lines 109-111) doesn't clean at all, so the two providers behave differently.
- **Failure scenario:** a chunk ends in `"...the stack.\n\n"` and the next begins with `"## Queues"`. The output becomes `"...the stack.## Queues"`, a broken heading. A chunk ending with a closing code fence loses it, so the rest of the document renders as code. Every revision tool (`revision_service.py`), study assistant (`study_assistant_service.py:174-180`) and legacy note stream is affected.
- **Better approach:** never post-process stream chunks. Yield `chunk.text or ""` unchanged, and do any fence or think cleanup once on the assembled text, client-side or after streaming finishes.

### H7. Slide classification drops real content before planning [V]
- **Classifier:** `document_intelligence.py:37` tags as QUIZ any slide matching `\b(quiz|question|q\d+|self test)\b` and checks this first. `build_planner_input` (line 122) then removes QUIZ, SUMMARY, ADMINISTRATIVE, FORWARD_REFERENCE and similar slides from the planner input. False positives:
  - "question" ("the halting question", "research question")
  - "Q1" in content
  - "conclusion" (logic slides)
  - "schedule" / "admin" (OS scheduling, admin privileges)
  - "subsequently" (any prose)
  - "goals"
- **Extractor (PPTX):** `document_structure_service.py:26-31` marks a slide as a quiz if any shape contains the substring `"think"` (which also matches "thinking"), `"discussion"` or `"questions"`. It then drops the slide title (lines 38-43) and prepends `"## Self Test"`, which guarantees the QUIZ classification downstream.
- **Failure scenario:**
  1. A "Design Thinking Process" slide loses its title.
  2. It's labelled Self Test and filtered out.
  3. The planner never sees it, so no topic covers it.

  The 20% fallback (lines 125-126) only kicks in when almost everything is noise.
- **Better approach:**
  - Classify mainly on the title or first line, not on body substrings.
  - Require stronger evidence for QUIZ: a question mark plus options A-D, or a title matching the pattern.
  - Remove the `"think"`/`"discussion"` heuristic from the extractor and keep classification in one place.
  - Down-weight noisy slides instead of deleting them, and log which slides were dropped and why.

## Medium

### M1. Cache keys ignore model, prompt version and settings [V]
- **Generation cache:** `generation_engine.py:46` uses `sha256(planner_input JSON) + "_v3"`. That ignores `model`, `style` and `custom_instructions` (all accepted at `generate.py:20-24`), as well as prompt or policy changes unless someone hand-bumps `_v3`.
- **Job pipeline:** `api/generation.py:148-149` passes `content_hash=job_id`. That isn't a content hash, so nothing is ever reused, and every LO in a job shares the same key (`update_cached_learning_object` has to disambiguate by title).
- **Stable id:** `utils/parser.py:76` sets `stable_id = title.lower().replace(" ", "-")`, which isn't document-scoped. Every deck's "Introduction" collides. The unused `generate_stable_id` sits right next to it.
- **Failure scenario:** a prompt improvement ships, and users keep receiving the old cached notes forever. Switching to a stronger model returns the weaker model's cached output.
- **Better approach:**
  ```python
  PROMPT_VERSION = "gen-2026-07-01"   # bump in prompts/ module
  key = sha256(json.dumps({"doc": doc_hash, "model": model, "prompt": PROMPT_VERSION,
                           "policy": STANDARD_POLICY_HASH, "style": style}, sort_keys=True).encode()).hexdigest()
  stable_id = f"{doc_hash[:12]}:{slugify(title)}"
  ```

### M2. Signals force most capabilities to REQUIRED, which contradicts the anti-hallucination policy [V]
- **Per-type profile:** `educational_signal_profiles.py` gives ALGORITHM `formula`, `code`, `diagram`, `memory_trick`, `common_mistakes` and `example` all True. `capability_resolver.py:12-24` promotes each True signal to `required`. An algorithm topic therefore requires 11 fields and the recommended/optional tiers in `capability_profiles.py` mean nothing.
- **Document-wide hints:** `educational_signal_builder.py:17-34` uses substring checks over all exam hints for the whole document:
  - `"code"` also matches decode/encode
  - `"vs"` matches as a substring
  - `"process"` is everywhere

  So one quiz line mentioning "code" makes `code_example` REQUIRED for every topic.
- **Contradiction:** the generator prompt then says formula is required but also "DO NOT hallucinate; strictly rely on source" (`generation_service.py:73-74`, `educational_policy.py:52-59`).
- **Two pipelines:** `generation_engine.py:67` calls `resolve_capabilities(btype)` without signals, so the two pipelines produce different notes for the same input.
- **Failure scenario:** a history lecture with one "code of conduct" quiz line gets invented code snippets in every topic.
- **Better approach:** let signals upgrade by at most one tier (optional → recommended), use word-boundary regex, scope hints to the topic's own slides, and never force-require `formula`/`diagram` when `strict_to_source=True` and the source slides lack them.

### M3. Per-topic source slides are computed and then thrown away; the full document goes to one call [V]
`educational_context_builder.py:27-34` builds `source_slides_text`, but `generation_service.py:84` uses only `contexts[0].full_document_text`. The prompt never sees it, and neither does `document_metrics`. `ClassifiedSlide.educational_analysis` (`document_intelligence.py:13-24,116`) is computed and never read, and its formula regex `[=\+\-\*/\^]` is true for any hyphen anyway. `source_slides` mapping (`utils/parser.py:63,73`) only works if the LLM echoes the exact title, so `advanced_practice_service.py:40` (`count = 3 if len(source_slides) > 2 else 1`) almost always produces 1.
- **Better approach:** send each topic its own `source_slides_text` (plus a short document outline) and generate per topic (also fixes H4). Carry the planner's concept index through the response (`"concept_id": 3`) instead of matching on titles. Delete the unused analysis or wire it up.

### M4. PDF/PPTX extraction loses or duplicates content [V code / I impact]
`document_structure_service.py`:
- **PDF tables are duplicated.** Lines 92-109 extract them as Markdown, then lines 112-130 extract the same text again as plain spans, because table bounding boxes aren't excluded.
- **PDF lines are fragmented.** Each span becomes its own paragraph (line 132 joins with `"\n\n"`), so a sentence with one bold word becomes three paragraphs.
- **Heading threshold is absolute.** `size > 14` (line 121) turns every body line of an 18 pt slide-PDF into `##`. Use a size relative to the page's median.
- **PPTX group shapes are never recursed**, so their text is lost, and speaker notes are ignored. Lines 39-41 claim to keep TITLE/SUBTITLE but check placeholder types `(1, 3)`, which are TITLE and CENTER_TITLE. SUBTITLE is 4.
- **Errors use `print`** (line 110).
- **Live path:** `document_parser.py` (the live one) has no `.pptx` branch at all. PPTX files fall to the "read as UTF-8 text" fallback (lines 123-127), hit the bare `except:`, and `upload.py:63-66` stores `"Could not extract text from this file: Unsupported file format: .pptx"` as the note's markdown. That string is then sent to fact extraction. Images store `"[IMAGE_FILE]: <server path>"` (line 121), which leaks a server path into user content. `.doc` is routed to python-docx, which can't read the binary format, and python-docx isn't in requirements (lines 5-8 swallow the `ImportError`, leading to a `NameError` later).
- **Better approach:** one extractor module (`extraction/`) returning `ExtractedDocument` for pdf/pptx/docx/md/txt, used by both upload and generation. Group PDF spans per line, skip text inside table bboxes, recurse group shapes, and return a typed "unsupported" error instead of storing error strings as content.

### M5. Advanced practice: one bad item empties a category, and "complete" is reported on failure [V]
`advanced_practice_service.py:55-58` (and the same pattern at 77-80 and 99-102) uses list comprehensions inside one `try`. If `ExamPrediction(marks="10 marks")` fails, both lists from that pass are lost. `_invoke_llm` returns `{}` on any error (lines 33-35), and `status.*_complete = True` is set unconditionally (lines 62, 84, 106), so the UI can't tell "failed" from "nothing to ask". Coding challenges are requested for every topic, including non-code ones (`ASSESSMENT_PROMPT`). The three passes run sequentially per topic, so a 6-topic deck makes 18 serial calls.
- **Better approach:** validate per item. Add `failed`/`error` to `AdvancedPracticeStatus`. Gate coding challenges on `code_example` being present. Run passes concurrently, or merge them into one structured call per topic.

### M6. Prompts and "revision" features are implemented three or four times; prompts live inside services [V]
- **Where prompts live:** `prompts/` holds only `advanced_practice_prompt.py`. Inline prompts sit in:
  - `planning_service.py:25-63`
  - `generation_service.py:87-121`
  - `revision_service.py` (5 prompts)
  - `study_assistant_service.py:5-99` (10 prompts)
  - `prompt_service.py:4-10` (5 styles)
  - `ai_pipeline.py` (2 prompts)
  - `api/chat.py`
- **Overlapping feature implementations:**
  - Revision sheet / mind map / cheat sheet: `revision_service.generate_*`, `study_assistant_service` `"revision"`/`"mindmap"`, `prompt_service` `"cheat_sheet"`/`"revision_notes"`, and the deterministic `CheatSheetRenderer`.
  - Flashcards: `FlashcardRenderer` (from LearningObjects), `parse_markdown_to_flashcards` (regex over the *rendered* Markdown, `study_assistant_service.py:103-133`), and the LLM `"flashcards"` prompt.
  - MCQs: `MCQRenderer`, `parse_markdown_to_mcqs`, and the LLM `"mcq"` prompt.
- **"Strip ```json / `<think>`" cleanup** exists four times: `gemini_service._clean_response`, `utils/parser.py:25-46`, `advanced_practice_service.py:27-33`, `ai_pipeline.py:68`.
- **Better approach:** move every template into `prompts/` as named, versioned constants (that version feeds the M1 cache key). Keep one deterministic revision engine operating on `LearningObject`s, with the LLM path used only when structured objects don't exist. Keep one response-cleanup function in the gateway.

### M7. Study-assistant shortcut silently ignores the request [V]
`study_assistant_service.py:163-173`: if the context contains `**Definition:**` anywhere, flashcards and MCQs are produced by regex instead of the LLM. `re.search` finds only the first topic, so a 10-topic document yields at most 5 cards about topic 1. `quantity`, `difficulty` and `language` are ignored. The MCQs have placeholder options `"Incorrect option 1"` and the correct answer is always A (definition) or B (mistake) (lines 145-149).
- **Better approach:** delete the shortcut. Generate from the stored `LearningObject` JSON (FlashcardRenderer/MCQRenderer) and honour `quantity`.

### M8. Legacy notes path always crashes; `custom_instructions` is a template-injection vector [V]
`prompt_service.py:31` puts `{max_words}` into the template, but `llm_service.py:35` calls `prompt.format(text=chunk)`, so a `KeyError` is raised on the first chunk. `prompt_service.py:23-24` f-strings user `custom_instructions` into a `PromptTemplate`, so any `{` or `}` the user types (JSON, code) becomes a template variable and also raises. Even if it worked, the 100-char overlap (`llm_service.py:12`) duplicates content in the output, and the ~312-token output cap (H4) truncates every chunk.
- **Better approach:** delete `LegacyEngine`, `llm_service` and `prompt_service` (`USE_TWO_PASS_ENGINE=True` already bypasses them). If style templates are kept, pass user text as a *variable*, never into the template string.

### M9. Embeddings/search: linear JSON scan, mixed-model vectors, unbounded chunks [V code / I limits]
`embeddings_service.py`:
- **Linear scan.** Vectors are stored as a JSON text blob per project. `search_knowledge_base` (lines 97-131) runs `json.loads` on every project's blob and computes a pure-Python cosine on every query, which is O(projects × chunks × dims). The project already runs Postgres (Supabase), where pgvector would make this one indexed query.
- **Mixed-model vectors.** The reuse map is keyed on chunk text only (lines 49-56), and no model id is stored. Changing `DEFAULT_EMBEDDING_MODEL` mixes vectors from different models. `compute_cosine_similarity` (lines 13-19) uses `zip`, which silently truncates mismatched dimensions and returns garbage scores without an error.
- **No task types.** `RETRIEVAL_DOCUMENT`/`RETRIEVAL_QUERY` aren't set, which lowers retrieval quality.
- **Unbounded chunks.** `MarkdownHeaderTextSplitter` (lines 39-44) has no size cap. Raw extracted text with no headers becomes one chunk for the whole document, which goes past the embedding model's input limit (truncated, so only the start is searchable). There's no batch-size limit on `embed_content` either.
- **Client per call.** `_build_client()` builds a new client every call (lines 76, 85). `_extract_embeddings` (lines 22-25) is dead. Errors go to `print` (line 126).
- **Better approach:** add a `chunks(project_id, idx, text, embedding vector(768/3072), model, created_at)` table with pgvector and an HNSW index. Split with header splitting followed by `RecursiveCharacterTextSplitter(chunk_size≈1500)`. Batch embeddings in groups of ≤100, store the model id, and re-embed on mismatch.

### M10. Context resolution is unbounded and feeds "No context found." to the LLM [V]
`context_service.py:8` calls `get_projects()` even for `scope_type="file"`, and lines 46-49 do N+1 `get_project` calls. A "collection" scope concatenates every document's full markdown with no token budget, then `revision_service` sends it all with `max_output_tokens=1024`. With no match the function returns the string `"No context found."` (line 52), and the LLM happily writes a "revision sheet" about nothing.
- **Better approach:** return `None` or raise a 404. Cap context by token estimate, using retrieval (M9) to select the top chunks for large scopes.

### M11. Blocking sync calls inside `async def` generators [V]
`revision_service.py` functions are `async def` but iterate the synchronous `generate_text_stream`, which blocks the event loop for the entire generation, and every other request stalls. **Better approach:** make them plain `def` generators (Starlette runs sync iterators in a threadpool), or use the SDK's async client (`client.aio.models.generate_content_stream`).

## Low

- **L1 Renderer: multi-line text breaks callouts [V].** `markdown_renderer.py:67,72,77,82` and the advanced-practice answers at 103-125 prefix only the first line with `>`. Multi-line LLM text escapes the `[!NOTE]`/`[!TIP]` block. Fix with `"\n".join("> " + l for l in text.splitlines())`.
- **L2 Renderer: Mermaid and code fences [V].** `render_mermaid_diagram` (lines 52-62):
  - It only checks a keyword prefix. An LLM answer already wrapped in ```` ```mermaid ```` fails the check and is dumped raw inside a blockquote.
  - `erDiagram`, `mindmap`, `pie` and `timeline` are rejected.
  - There's no syntax validation. At minimum, strip existing fences, check the first token against the full list, and balance brackets. Or validate client-side and fall back.

  `render_code_example` (lines 31-44) double-fences code that already has ```` ``` ````, breaks if the code contains ```` ``` ````, and `"def "` in prose labels it Python. Prefer asking for `{language, code}` in the schema.
- **L3 Renderer: formula `$` stripping [V].** Line 22 removes every `$`, which also corrupts formulas containing a literal dollar or `\$`. Strip only the outer delimiters.
- **L4 Deterministic MCQ quality [V].** `mcq_renderer.py:13-21`:
  - Distractors are fixed placeholders ("A fundamentally different theory.") plus the literal string `"Something related to the comparison table"`.
  - `common_mistakes` (a paragraph) is used as a "definition" option, so the correct answer is obvious.
  - Duplicates aren't checked. If a distractor equals the definition, `options.index` (line 24) picks the first.
  - `random.shuffle` is unseeded (line 23), so the "deterministic" engine reorders answers on each run.

  Better: draw distractors from sibling topics' definitions in the same document, dedupe, and use a seeded `random.Random(stable_id)`.
- **L5 Revision engine output discarded [V].** `api/generation.py:172-175` calls `mcqs()`, `recall()` and `cheatsheet()` and throws the results away, and only the flashcard count is kept. Persist the results or don't compute them.
- **L6 `print` debugging and leftover scaffolding [V].**
  - `print` is used in `ai_pipeline.py:39,70`, `llm_service.py:29,37,42`, `document_structure_service.py:110`, `embeddings_service.py:126` and `api/generation.py:155-156`, where it duplicates the `logger.error` lines.
  - `planning_service.py:75` logs the full raw LLM response at INFO.
  - `generation_engine.py:30-33` has an empty `TwoPassSequentialEngine` stub.
  - `generate.py:48-58` cleans and chunks text only to fill `X-Document-Chunks` headers. That work is unused by the two-pass engine, which receives the *uncleaned* `extracted_doc`.
  - Benchmark scripts under `Backend/benchmark/` import the deleted `app.services.renderer`.

  Use `logging` everywhere and move diagnostics behind a debug flag.
- **L7 `preprocessing_service.clean_document` [V].** Line 22 drops any line that is only digits (values in tables or code). The "Heuristic 3" block (lines 25-28) is a no-op `pass`. `classify_document` scores substrings of the first 2,000 chars ("api" matches "capital", "class" matches "classical").
- **L8 In-memory job registry [V].** `job_service.py:8` keeps jobs in a module dict. With `start.ps1` running `--reload`, any file save wipes in-flight jobs and kills the daemon advanced-practice thread mid-write. Persist job state in Postgres if the pipeline is revived.
- **L9 Policy fields unused [V].** `CapabilityRule.required` and `strict_to_source` (`educational_policy.py:5,8`) are never read. `"example"` is `required=True` in the policy but only recommended or optional in the profiles. Two sources of truth.
- **L10 Import-order dependency for env [V].** `ai_pipeline.py:8` and `chat.py:16` read `GEMINI_API_KEY` at import. That only works because `models/database.py:6` happens to call `load_dotenv()` earlier in `main.py`'s import chain. Centralised settings (H3) fixes this.

---

## Recommendations: top-5 fix list

1. **Decide what's live and remove the rest (H1).** Either port the SQLite helpers to SQLAlchemy and mount the StudyForge routers, or delete the dormant tree. Delete the confirmed-dead modules regardless: `pdf_service.py`, `capability_mapper.py`, `llm_service.py` + `prompt_service.py` + `LegacyEngine`, `generation_engine.py` (or fix its renderer import), and fix the benchmark imports. Add an "import every module" smoke test. Bring `requirements.txt` in line with the venv (`openai`, `python-docx`, real `google-genai`/`json-repair` versions; drop `google-generativeai`).
2. **One LLM gateway with central config (H2, H3, H6, L10).** Model ids come from settings with no `"gemini-1.5"`/`"qwen3"` remapping. Use a single `google-genai` client, `tenacity` retries, an explicit timeout, `thinking_budget` control, `response_schema` structured output, `None`-safe text, and untouched stream chunks. Migrate `ai_pipeline.py` and `chat.py` onto it, and make failures set `status="failed"` instead of `"complete"`.
3. **Make generation robust (H4, H5, M3, M5).** Generate per topic with that topic's source slides and a sized output budget. Validate per item with coercing validators. Detect `MAX_TOKENS` instead of repairing truncated JSON. Surface planner and generator fallbacks as job warnings.
4. **Fix extraction and classification (H7, M4).** Use one extractor for upload and generation (with PPTX support on the live path). Classify on titles with stricter QUIZ rules, remove the `"think"` heuristic, merge PDF spans per line, and dedupe table text. Log dropped slides.
5. **Correct cache keys and move search to pgvector (M1, M9).** Key caches on content + model + prompt version + policy/style, and scope `stable_id` to the document. Store the embedding model alongside vectors, chunk with a size cap, and query with an indexed pgvector search instead of scanning JSON blobs.

Sources consulted for runtime claims: [Gemini 1.5 Flash retirement thread](https://discuss.ai.google.dev/t/gemini-1-5-flash-retirement-date/83258), [Gemini API deprecations](https://ai.google.dev/gemini-api/docs/deprecations), [python-genai #782: thinking vs max_output_tokens](https://github.com/googleapis/python-genai/issues/782), [python-genai #626: None response with max_output_tokens](https://github.com/googleapis/python-genai/issues/626). Content was rephrased for compliance with licensing restrictions.
