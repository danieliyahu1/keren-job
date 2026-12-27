# CV Adjustment

Tailor the master CV to one specific job posting before applying. The CV is the
**single source of truth**: reorder, reword, split and trim what is already there.
Never invent roles, tools, metrics, employers, dates or activities.

Mandatory first step of `job-application`. No posting is submitted with the master CV.

## Screen the application form before tailoring

Before spending the CV step, open the posting's apply form in the browser and read
its whole visible text, including the required fields. Some forms carry conditions
that make them un-submittable for an automated agent even though the board is
non-authenticated and the role fits:

- an explicit employer instruction such as "we ask that you don't use AI assistance"
  during the application, and/or
- **mandatory** free-text essay questions that must be in the candidate's own voice
  ("Tell us about you and why you're excited to apply", "Tell us about a project
  you're proud of").

If either is present, stop: do not submit AI-written answers. Report **Blocked** with
the exact clause and the required fields. Same read also surfaces the cheap hard
stops (address / postcode walls, work-authorization questions) before any CV work
is wasted.

## Source of truth

| What | Path |
| --- | --- |
| Master CV | the `.docx` path given in the request (for AUTO_APPLY: `<work-dir>/<filename>.docx`) |
| Tailored output | `<master-dir>/tailored/<job-slug>/<same filename as master>` |
| Scripts | `.opencode/skills/job-application/scripts/` (`dump_docx.cjs`, `tailor_docx.cjs`) |

The master CV is read-only. Never overwrite it. Never upload the master CV; attach
the tailored copy. Never delete the master; delete only `<master-dir>/tailored/`
when the attempt ends.

If the master file is missing or unreadable, stop and report it. Do not reconstruct
a CV from memory.

## Rules

1. Prefer reordering, rewording, emphasizing, splitting or deleting existing content.
2. Never fabricate. Add only what the CV states, or what the user's own public
   GitHub verifies.
3. Lead with the experience most relevant to the posting.
4. Keep protected sections verbatim unless the user asks otherwise.
5. Surface honest gaps; do not paper over them.
6. Preserve the original fonts, styles, headers, hyperlinks and section layout.
7. Default to English and `.docx` output unless the user asks for another language.
8. Check public GitHub only for technical gaps; use a README or code as proof. A
   fork counts only as a contribution.

## Workflow

1. **Read the master CV.**
   `node .opencode/skills/job-application/scripts/dump_docx.cjs "<master.docx>"`
2. **Read the job description** from the posting.
3. **Map requirements to CV facts.** Mark unmet requirements as gaps; verify
   technical gaps against public GitHub before reporting them.
4. **Plan the rewrite.** Choose the headline, section order, role order, and which
   bullets to keep, split, merge or drop.
5. **Build one tailored file** into `<master-dir>/tailored/<job-slug>/` with
   `tailor_docx.cjs` (never overwrite the master). `<job-slug>` names the
   adjustment, e.g. `twine-software-engineer-customer-solutions`; the generated
   file keeps the **same filename as the master**, exactly one output file:
   ```bash
   node .opencode/skills/job-application/scripts/tailor_docx.cjs \
     --src "<master.docx>" \
     --out "<master-dir>/tailored/<job-slug>/<master filename>" \
     --spec /tmp/spec.json
   ```
   The spec is a JSON file in the shape described at the top of `tailor_docx.cjs`.
   Each content segment is `[text, bold, italic]`; add a fourth element with the URL
   (`[text, bold, italic, "https://..."]`) to emit a real Word hyperlink with its
   relationship. Links in kept paragraphs are preserved. `keep_until` keeps whole
   top-level paragraphs/tables through that paragraph index, so a table is never cut
   open; tables before the cutoff keep their layout.
6. **Verify** the output by dumping it again: styles, hyperlinks, page count,
   protected sections intact, exactly one file in the folder.
7. **Report** the file path, the change map and the honest gaps. Never paste CV
   text into the board.
8. **Return to `job-application`** and attach the tailored file to the form.

## Scripts

Run these; do not re-implement their logic inline.

| Script | Purpose |
| --- | --- |
| `.opencode/skills/job-application/scripts/dump_docx.cjs <file.docx>` | Dump paragraphs, styles and structure for inspection. |
| `.opencode/skills/job-application/scripts/tailor_docx.cjs --src --out --spec` | Rebuild a `.docx` from the master, cloning its formatting. |

All are Node built-ins only (`fs`, `zlib`, `path`) — no install step.

## Do / Don't

| Do | Don't |
| --- | --- |
| Keep facts, dates, employers and links truthful | Add skills or experience not present |
| Reorder and reword to match the posting | Change the master CV in place |
| Describe gaps honestly | Leave a tailored CV folder behind |
