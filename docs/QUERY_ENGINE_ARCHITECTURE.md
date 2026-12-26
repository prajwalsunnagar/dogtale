# Dogtale Query Engine Architecture

**Status:** Phase 1–3 initial implementation underway  
**Target branch:** `whatsapp-manager-baseline`  
**Scope:** WhatsApp Manager's local question-answering pipeline

## 1. Decision

Dogtale should **not** try to solve every question with either hundreds of hardcoded query handlers or a smarter language model alone.

Use a **hybrid query engine**:

1. A lightweight query-understanding layer identifies what the user wants and extracts constraints.
2. A deterministic local results engine answers questions that can be resolved by searching, filtering, counting, grouping, sorting, or returning stored records.
3. The on-device language model is used only when the task genuinely requires semantic interpretation, synthesis, or natural-language explanation.
4. A confidence and evidence gate decides whether the deterministic result is safe to return or whether to use the model / ask for clarification.

The model remains important, but it should not be the default database query engine.

## 2. Why this approach

The current Qwen 0.5B inference path can take a long time in the Android Studio emulator. Earlier measurements showed that prompt evaluation, rather than SQLite retrieval, was the dominant cost. Exact local lookups can complete in milliseconds and should not pay the cost of loading the model, embedding search, prompt evaluation, and generation.

### Option A — Add a separate path for every phrasing

**Advantages**
- Very fast for known questions.
- Easy to reason about for a small number of intents.
- Deterministic answers for supported cases.

**Trade-offs**
- Many overlapping regular expressions become difficult to maintain.
- New wording can miss the intended path.
- Query-specific patches do not scale to the long tail of natural language.
- Similar logic gets duplicated across handlers.

**Decision:** Keep a small number of reusable intent handlers, not one handler per sentence.

### Option B — Make the language model smarter/faster and use it for everything

**Advantages**
- More flexible wording and multi-step interpretation.
- Better suited to summaries, decisions, sentiment, and ambiguous questions.
- Less hand-written phrase matching.

**Trade-offs**
- Inference still costs time, memory, and battery on-device.
- A small model can misunderstand names, dates, counts, and constraints.
- Generated counts and lists can be inaccurate even when the source records are available.
- Model optimisation cannot remove unnecessary inference from simple database questions.

**Decision:** Improve model performance and quality, but use it selectively. A faster model is a complement to the query engine, not a replacement for it.

## 3. Target pipeline

```text
User question
     |
     v
Normalize question
     |
     v
Query understanding
(intent + topic + sender + date range + filters + requested output)
     |
     v
Local retrieval (SQLite keyword / structured indexes)
     |
     v
Results engine
(search / list / count / distinct / group / rank / date filter)
     |
     +---- Exact, sufficient evidence? ---- Yes ---> Format result locally
     |                                            |
     No                                           v
     |                                      Evidence + answer
     v
Semantic retrieval (only when useful)
     |
     v
On-device LLM (summarize / explain / infer cautiously)
     |
     v
Evidence and confidence check
     |
     +---- Insufficient / ambiguous ---> Ask a focused clarification
     |
     v
Answer with source-grounded wording
```

The fast path must avoid model loading, embedding search, and prompt construction whenever structured local operations are sufficient.

## 4. Query representation

Replace the idea of parsing a whole sentence into one keyword with a structured query object. The exact Java class/API can be decided during implementation, but it should represent:

| Field | Purpose | Example |
|---|---|---|
| intent | Operation requested | `LIST_MESSAGES`, `COUNT_SENDERS` |
| topic | Subject to search | `meeting` |
| sender | Optional person/contact | `Rahul` |
| date range | Optional time constraint | tomorrow, last week |
| event type | Source category | WhatsApp notification |
| output mode | Desired shape | messages, names, number, summary |
| sort/order | Optional ordering | most frequent, newest first |
| limit | Maximum results | 10 |

Parsing should use reusable signals and phrase patterns, not a giant list of complete questions. Preserve the original question so fallback interpretation has the full context.

## 5. Initial intent catalogue

Build a small set of reusable operations. These are operation types, not separate implementations for every possible wording.

| Intent | Example questions | Local operation |
|---|---|---|
| `LIST_MESSAGES` | "Show messages about the meeting" | Return matching original messages |
| `FIND_PERSON_MESSAGE` | "What did Rahul say about the meeting?" | Filter by sender and topic |
| `LIST_SENDERS` | "Who talked about the meeting?" | Distinct sender names |
| `COUNT_MESSAGES` | "How many messages mention the meeting?" | Count matching records |
| `COUNT_SENDERS` | "How many people discussed it?" | Count distinct senders |
| `RANK_SENDERS` | "Who mentioned it most?" | Group by sender, sort by count |
| `LIST_TASKS` | "What do I need to do tomorrow?" | Query extracted action items |
| `FILTER_BY_DATE` | "What did I receive yesterday?" | Date-range filter |
| `SUMMARIZE_TOPIC` | "Summarize what everyone decided" | Retrieve evidence, then LLM synthesis |
| `ANSWER_FROM_CONTEXT` | "Why did Rahul ask for the report?" | Evidence retrieval, then cautious LLM answer |

The first eight operations should normally be deterministic when the stored data supports them. Summarization and open-ended explanation are model tasks.

## 6. Results engine responsibilities

The results engine should expose reusable operations over retrieved local events:

- **Filter:** topic, sender, event type, date range.
- **List:** original messages with sender and timestamp.
- **Distinct:** unique senders or other unique fields.
- **Count:** records or distinct values.
- **Group:** messages by sender, topic, or date.
- **Rank:** groups by count or recency.
- **Task lookup:** structured action items and status/due date.
- **Format:** concise names, counts, lists, or message timelines.

Counts and rankings must be calculated from records, never guessed by the language model. Keep source event IDs available internally so results can be traced to local evidence.

## 7. Fallback and correctness rules

- If a deterministic intent is recognised and retrieval is sufficient, return the deterministic result immediately.
- If topic or date interpretation is ambiguous, ask one focused clarification rather than silently broadening the search.
- If exact retrieval finds too little, semantic retrieval may expand the candidate set. Do not mix semantic matches into exact counts without clearly defining the matching rule.
- Use the LLM for synthesis only after gathering relevant source records.
- Do not let the LLM invent messages, senders, dates, decisions, or counts.
- If evidence is insufficient, say so.
- Keep the original message available for direct quote/lookup questions.
- Never claim to have read WhatsApp's private database. Dogtale can only use information exposed through permitted Android notifications and other explicitly granted sources.

## 8. Model performance work

Model optimisation remains worthwhile for the requests that need generation:

- Keep prompts short and include only relevant evidence.
- Limit context size and output tokens.
- Avoid loading the model for deterministic paths.
- Measure model load, prompt evaluation, token generation, and total latency separately.
- Benchmark on the actual target environment; Android Studio emulator timings are not equivalent to physical-device performance.
- Evaluate answer quality as well as speed before changing model size or quantisation.

Do not spend time optimising inference for a question that can be answered by a SQLite query.

## 9. Implementation plan

### Phase 1 — Stabilise the existing fast paths
- Keep direct sender-message lookup, action-item lookup, message listing, and participant listing working.
- Add regression tests for each supported intent.
- Confirm the fast paths skip semantic retrieval and Qwen.

### Phase 2 — Introduce structured query understanding
- Add a query/intent model with topic, sender, date range, event type, output mode, and limit.
- Separate intent detection from keyword cleanup.
- Add parser tests with multiple phrasings, spelling variations, and punctuation.

### Phase 3 — Build reusable local operations
- Centralise filter/list/count/distinct/group/rank logic.
- Route the initial intent catalogue through these operations.
- Keep SQL and aggregation logic out of phrase-specific branches in the assistant.

### Phase 4 — Add confidence-aware fallback
- Detect missing or ambiguous constraints.
- Use semantic retrieval for recall, not as an automatic substitute for exact filtering.
- Use Qwen for summaries and explanations grounded in retrieved events.

### Phase 5 — Benchmark and expand
- Test a varied question set, not just one successful example.
- Track intent accuracy, retrieval precision, answer correctness, and latency.
- Add new operation types only when real user questions require them.

## 10. Test and acceptance matrix

Use a repeatable local dataset containing varied senders, message types, topics, dates, duplicate senders, and messages with no action request.

For each test, record:
- Expected intent and extracted fields.
- Expected matching event IDs / sender set / count.
- Actual answer correctness.
- Whether semantic retrieval ran.
- Whether the LLM ran.
- End-to-end latency.

Initial acceptance targets:

- Exact list/count/distinct/group/rank questions return source-grounded results.
- Equivalent phrasings map to the same intent and constraints.
- Deterministic queries do not load Qwen or run semantic search unnecessarily.
- Counts and unique sender names match the underlying SQLite records.
- Ambiguous questions do not silently return misleading results.
- Model-backed summaries cite or identify the local evidence they were based on.
- Performance is reported separately for emulator and physical device.

## 11. Current implementation status and known gaps

Implemented on `whatsapp-manager-baseline`:
- `QueryInterpreter` now produces reusable intent types for message lists, sender lists, message counts, unique-sender counts, sender rankings, and person-filtered message lists.
- `ResultsEngine` centralises deterministic list/count/distinct/group/rank formatting over locally retrieved events.
- `RagAssistant` routes those intents through the shared engine and skips semantic retrieval and Qwen for them.
- Existing extracted action-item lookup and direct "what did <person> ask me to do" lookup remain separate fast paths.

This is an initial deterministic query engine, not complete natural-language understanding. It currently uses rule-based phrase signals and keyword retrieval; date-range parsing, stronger ambiguity/confidence handling, automated regression tests, and summary intents remain future work.

**Important:** The current participant path depends on the notification title representing the sender and on keyword retrieval finding the topic. Validate this against real notification shapes, not only synthetic test data.

## 12. Product principle

**Understand once. Execute with reusable operations. Generate only when necessary.**

Dogtale should support many ways of asking the same thing without implementing every sentence separately. Deterministic local computation provides speed and exactness; the on-device model provides flexible interpretation and synthesis where it adds real value.
