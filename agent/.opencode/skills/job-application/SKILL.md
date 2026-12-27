---
name: job-application
description: Applies to one job posting on the user's behalf. Always tailors the master CV first via cv-adjustment, then fills the non-authenticated form, submits, and reports Applied or Blocked. Use for AUTO_APPLY requests or when the user asks to apply to a job.
---

# Job Application

Apply to one job posting on the user's behalf. The app records the outcome on the
user's board — never edit any board or database yourself.

| Part | Location | Role |
| --- | --- | --- |
| **1. CV adjustment** | `references/cv-adjustment.md` + `scripts/dump_docx.cjs`, `scripts/tailor_docx.cjs` | Mandatory first step. Tailor the master CV to this posting. |
| **2. Application** | this file | Screen the form, fill it with the tailored CV and submit. |

All script paths are relative to the workspace root, e.g.
`.opencode/skills/job-application/scripts/dump_docx.cjs`.

## Inputs

- **AUTO_APPLY request:** the block gives the master CV path (a `.docx` in its own
  work directory). Pick ONE job that fits that CV from HireMe using the
  `hiremetech-jobs` skill, then follow the steps below. Never modify the master file.
- **Chat request:** the job and the CV come from the conversation. If there is no
  CV file or CV text yet, ask for it once before applying.

## Step 1 — Adjust the CV first (mandatory)

**You must adjust the CV before applying.** No posting is submitted with the master CV.

Read `references/cv-adjustment.md` and follow it in full before touching the form:

1. Read the master CV (`.docx`) with `dump_docx.cjs`.
2. Read the job description from the posting.
3. Map requirements to CV facts; mark unmet requirements as honest gaps.
4. Build one tailored `.docx` inside `<master-dir>/tailored/<job-slug>/` with the
   same filename as the master, preserving formatting and hyperlinks.
5. Verify styles, hyperlinks, page count and protected sections by dumping it again.
6. Report the file path, the change map and the honest gaps.

The CV is the single source of truth: reorder, reword, split and trim existing
content only. Never add roles, tools, metrics, employers, dates or activities the
CV does not state, except technical gaps verified from the user's own public GitHub.
Delete the `tailored/` folder when the attempt is finished (Applied or Blocked).

## Step 2 — Screen and apply

1. Read the job posting: title, company, URL, source.
2. Open the posting with the browser tool available to you. If the page is
   JS-rendered or empty, use the full browser.
3. Follow the apply route. Clicking Apply usually redirects to the employer's
   career page or an ATS. Fill the form there, not on the board.
4. Read the whole visible form first, including instructions and required fields.
   Stop and report **Blocked** if:
   - the form is **authenticated** (requires an account), or
   - the employer forbids AI assistance, or
   - a required field cannot be derived from the CV and the user must supply it, or
   - the form has a CAPTCHA, bot check, or email-code gate, or
   - the route lands on `greenhouse.io` / `job-boards.greenhouse.io` (excluded by user rule).
5. Fill the form from the tailored CV: name, email, phone, location, links. Use
   only facts in the CV.
6. Attach the tailored CV produced in Step 1. Confirm the page shows the filename.
7. Review before submitting. Submission is irreversible; check every required
   field and the attached file.
8. Submit and confirm the success message.
9. Delete the `tailored/` folder (never the master CV).

## Step 3 — Report

- For **AUTO_APPLY**, end the final message with exactly one line, no code fence:

  `APPLICATION_RESULT {"status":"applied","title":"...","company":"...","url":"...","reason":"..."}`

  or `"status":"blocked"` with the exact blocking reason. `status` is only
  `applied` or `blocked`.
- For chat requests, report the values submitted, the CV filename, the change map,
  the honest gaps, the outcome and follow-ups.

## Rules

1. Never sign in or create an account on the user's behalf.
2. Never invent data. Ask for anything missing in chat; report Blocked in AUTO_APPLY.
3. One application per posting.
4. Do not bypass CAPTCHAs, bot checks or email-code gates.
5. Never apply to Greenhouse — excluded by user rule.
6. Never skip Step 1. The submitted CV must be the tailored copy.
7. Never ask questions during AUTO_APPLY; work autonomously.
