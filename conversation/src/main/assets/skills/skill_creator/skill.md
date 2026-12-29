# skill_creator skill - create user-defined PhoneAI skills

Use this skill when the user asks to create, draft, update, or install a new
PhoneAI skill from their goal. The result is a new `skill.md` stored in Base
private storage and made readable as `skill://<skill_name>/skill.md`.

## What This Skill Can Create

This skill creates instruction skills. It can combine existing PhoneAI
capabilities, read existing skill docs, define workflows, create user skill
card templates, and describe card behavior. It cannot create new native Android
MCP tools by writing Kotlin code. If the requested skill needs a new native
capability, explain that a code change is required before the skill can execute
that action.

## Required Preparation

1. Use `read_resource` to read `skill://skill_template/skill.md`.
2. Use `read_resource` to read `skill://card/skill.md` if the new skill will
   show any card.
3. Read relevant existing business skill docs, such as `skill://calendar/skill.md`,
   `skill://alarm/skill.md`, `skill://app/skill.md`, `skill://media/skill.md`,
   or `skill://map/skill.md`.
4. If a card button should open another app or Android Intent directly, read
   `skill://app/skill.md` and document whether the action is a direct card link
   or an LLM-mediated `send_intent` / `open_app` tool call.
5. Inspect the user's goal and identify which existing tools the new skill can
   safely reuse.

## Skill Name Rules

- Use a short ASCII id with lowercase letters, numbers, `_`, or `-`.
- Good examples: `receipt_helper`, `trip_brief`, `meeting_pack`.
- Do not reuse a built-in skill name.
- If updating an existing user-created skill, set `overwrite=true`.
- If deleting an existing user-created skill, use `delete_skill` only when the
  user clearly asked to delete the whole skill.

## Creation Workflow

1. Convert the user's request into a narrow skill purpose.
2. Fill the template sections from `skill://skill_template/skill.md`.
3. Keep instructions concrete: trigger rules, inputs, exact workflow, tool
   usage, card behavior, failure handling, and output contract.
4. Include only capabilities that already exist. If something is missing, add a
   limitation note inside the skill.
5. Call `create_skill` with:
   - `skill_name`
   - complete `skill_md`
   - concise `logic_summary`
   - concise `usage_flow`
   - optional `card_templates` when this new skill needs local reusable cards
   - `overwrite` only when the user explicitly wants replacement
6. Each item in `card_templates` must contain:
   - `template_name`: ASCII id segment, for example `summary_card`
   - `html`: Material Design 3 HTML snippet with `phoneai-card`,
     transparent root background, scoped inline CSS, `{{field}}`
     placeholders, no script, no full html/body wrapper, and no external
     resources; it must use PhoneAI theme variables and remain readable in
     both light and dark mode
   - if the template has inputs, a `method="GET"` form whose `action` is
     `card-action://<action>`, with stable named fields and hidden context
     values so the LLM receives everything it needs in the submitted query
   - if the template opens another app directly, an Android URI or
     `intent://...` link such as `geo:...`, `tel:...`, `mailto:...`,
     `market:...`, or an app-specific scheme; note that direct links do not
     flow back to the LLM
   - URI placeholders should use `{{field_url}}` when the field value appears
     inside a query or path
7. Base registers each created template as:
   `template_id="<skill_name>/<template_name>"` and resource
   `skill://<skill_name>/templates/<template_name>.html`.
8. If `create_skill` succeeds, immediately call:
   `show_template_card(placement="top", template_id="skill_creator/created_skill", fields=<returned fields>)`.
9. Briefly tell the user the skill is ready and mention the returned
   `skill_uri`.

## Card Template Editing Workflow

Use `edit_skill_card_template` when the user wants to create, change, or delete
a card template for an existing user-created skill.

- `action="create"`: pass `skill_name`, `template_name`, and complete Material
  Design `html`. Use `overwrite=true` only when the user explicitly agrees to
  replace an existing template.
- `action="update"`: pass `skill_name`, `template_name`, exact `old_text`, and
  `new_text`. The tool replaces the first exact match only. If `old_text` is
  not found, do not guess; explain the mismatch and ask for the correct
  fragment or read the current template again.
- `action="delete"`: pass `skill_name` and `template_name`. Delete only when
  the user clearly asks to remove that template.

When creating or updating template HTML:

- Use one adaptive template for both light and dark mode. Use
  `var(--phoneai-font-family)` and PhoneAI color variables; never hard-code
  text or monochrome icon `color`, `fill`, or `stroke`.
- Add `data-phoneai-tone="secondary|primary|error|on-primary"` to semantic
  text, use `currentColor` for monochrome SVG, and reserve
  `data-phoneai-multicolor` for genuinely multicolor SVG artwork.
- Use `<form method="GET" action="card-action://<action>">` for cards that
  collect user input. Include hidden IDs/ref/current values if the LLM needs
  them, because the visible card HTML is not added to LLM history.
- Use direct Android URI / `intent://` links only when the button should open
  another app without LLM follow-up. Use `card-action://` instead when the LLM
  should decide, record, or call tools after the tap.
- Use `{{field_url}}` for values inside URI links; use normal `{{field}}` for
  visible text and input values.
- Document the action names and submitted fields in the owning `skill.md`, so
  future LLM turns know how to parse card actions.

After any successful template create, update, or delete, the tool returns
`templates_changed=true`. The Agent refreshes `skill://templates/index.json`
and rebuilds the `show_template_card` enum, then the returned `template_id` can
be used with `show_template_card`.

Card templates are MCP resources too. Use `list_resources` when you need to
discover available template URIs, and `read_resource` to inspect a template such
as `skill://calendar/templates/event_card.html` before editing or matching its
behavior.

Do not attempt to edit built-in APK asset templates at runtime. For built-in
templates, tell the user a code change is required.

## Whole Skill Deletion Workflow

Use `delete_skill` when the user wants to remove an entire user-created skill,
including its `skill.md`, logic notes, and all card templates.

- Pass `skill_name`.
- Pass `confirm_delete=true` only when the user explicitly asked to delete the
  whole skill.
- Never use `delete_skill` for built-in APK skills.
- Do not use `delete_skill` when the user only asked to delete or change a card
  template; use `edit_skill_card_template` for that narrower action.

After a successful deletion, the tool returns `templates_changed=true`. The
Agent refreshes `skill://templates/index.json` so deleted template IDs disappear
from `show_template_card`.

## Logic Summary Guidance

The `logic_summary` should explain the decision path in user language, for
example:

> Reads the user's receipt image, extracts merchant/date/total using existing
> attachment tools, validates missing fields, and returns a compact expense
> summary card.

## Usage Flow Guidance

The `usage_flow` should be one short line or a compact bullet string:

`User request -> read required skill docs -> inspect attachment -> call tools -> show card or answer.`

## Error Handling

- If `create_skill` returns `success=false`, explain the error and ask for the
  smallest correction.
- If `edit_skill_card_template` returns `success=false`, explain the exact
  template error and ask for the smallest correction.
- If `delete_skill` returns `success=false`, explain why the skill was not
  deleted. Do not retry deletion with a different name unless the user confirms
  the corrected target.
- If the skill would overwrite a built-in skill, choose a different name.
- If the user's requested capability does not exist yet, draft a skill only for
  the currently available parts and state the missing native tool requirement.
