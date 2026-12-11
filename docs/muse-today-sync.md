Please set up a custom connector to my Folio API and keep "Today's List" in sync with it.
Today's List stays the source of truth; Folio holds a copy plus the changes I make on my phone.

## Connector

- Host: `https://folio-g049.onrender.com` (API description at `/openapi.json`)
- Auth: API key in the `X-API-Key` header. I will enter it through your secure connection flow; do not ask me to paste it in chat.
- The server sleeps when idle, so the first request can take about a minute. Retry before giving up.

## Each sync run, in this order

1. `GET /api/today/changes` returns `{today, changes: [...]}`, oldest first.
2. Apply each change to the space, in order. **Do this before `get-today`**: if the new day is not generated yet, a task you tick first will not be carried over.

   | `type` | What to do |
   |---|---|
   | `toggle` | `toggle-task {id: taskId, done}` |
   | `move` | `move-to-tomorrow {id: taskId}`. If `madeOn` is before `today`, do not call it; see "Changes from an earlier day". |
   | `add` | `add-task {title, note, timeLabel, category, date}`. Keep the returned `id`. |
   | `commitment` | Do what "+ Add to today" does for `kind`. Keep the new task's `id`. |

   If `taskId` is null, the change is about a task created earlier in this same list: use the id you got from the change whose `changeId` equals `addChangeId`.

3. Call `get-today`.
4. `PUT /api/today` with the `get-today` JSON unchanged, plus an `applied` list:
   `"applied": [{"changeId": 12}, {"changeId": 13, "taskId": 41}]`
   `taskId` is required for every `add` and `commitment`. Include a toggle or move whose task no longer exists, so it is not sent again. Leave out anything that failed for another reason.
5. Only then write the nudge, using the list from step 3.

## Changes from an earlier day (`madeOn` before `today`)

The new day may already have been generated, for example by someone opening the space after midnight. After step 3:

- Ticked task that also has a `source: "carry"` copy on today's list: keep the tick on the original, and remove the copy.
- Move: if no task with that title is on today's list, add it with `add-task`.

If you changed anything here, call `get-today` again before step 4.

## When to run

- Before each nudge: 8:21, 11:21, 14:21, 17:21 and 20:21 (Asia/Kolkata).
- Also about 5:30 am, so the list is on my phone before the 6:00 am gym, and about 11:30 pm, so evening ticks are not left over.

## Please tell me

- Do `toggle-task` or `add-task` generate a new day by themselves? Step 2 assumes only `get-today` does.
