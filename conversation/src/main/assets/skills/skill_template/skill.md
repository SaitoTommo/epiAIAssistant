# skill_template skill - reusable PhoneAI skill.md template

Use this document as the starting point when creating a new PhoneAI skill.
A skill is an instruction file that teaches the assistant when to act, which
local MCP capabilities to use, what evidence to collect, and what to show the
user. A skill can orchestrate existing tools and card templates; it does not
create new native Android tools by itself.

## Required Header

Start every new skill with:

```markdown
# <skill_name> skill - <short purpose>
```

Then include the sections below. Keep the writing operational and concrete.

## Purpose

State the user-facing job in one or two sentences. Name the outcome the user
should receive, not just the topic area.

## Trigger Rules

- Use this skill when the user asks for <specific intent>.
- Do not use this skill when <nearby intent that belongs elsewhere>.
- If required context is missing, ask the smallest clarifying question or use
  the safest default documented in this skill.

## Inputs And Context

List what the assistant should inspect before acting:

- user message
- current conversation state
- attachments, screenshots, or selected images
- relevant existing skill docs, for example `skill://card/skill.md`
- MCP tool results and error objects

## Existing Capabilities To Reuse

Name the existing tools or skills the new skill depends on. For each one,
write when to call it and what fields matter.

Example:

| Capability | When to use | Important output |
| --- | --- | --- |
| `list_resources` | When the resource URI is unknown | MCP resource and template URIs |
| `read_resource` | Before using another business skill's protocol or inspecting a template | skill instructions, card protocol, template HTML, or other MCP resource text |
| `show_template_card` | When a registered template fits the result | template_id and fields |

## Workflow

Write numbered steps that the assistant can follow without guessing:

1. Confirm the user intent and required inputs.
2. Read any required skill docs.
3. Call the smallest set of tools needed.
4. Validate tool outputs and handle empty or failed results.
5. Produce the final answer or card.

## Card Behavior

If the skill shows UI, first read `skill://card/skill.md` with
`read_resource`. Prefer
`show_template_card` when a registered `template_id` exists. Use `show_card`
only when no suitable template exists.

Document:

- placement: `top`, `above_input`, or `inline`
- template_id, if any
- required fields
- what user actions should flow back to the LLM
- any `method="GET"` forms that submit user input through
  `card-action://<action>`, including each submitted field name and how the LLM
  should use it
- any direct Android URI / `intent://` links that open another app without
  flowing back to the LLM

## Card Template Creation

Create a card template when the skill needs a repeated visual result, a
confirmation card, a picker, or a status card that should be rendered locally
instead of hand-written by the LLM each time.

All card templates must be Material Design 3 style:

- root element includes the `phoneai-card` class
- root background remains transparent with `background:transparent!important`
  or `background-color:transparent!important`
- scoped inline CSS only, for example `.phoneai-card.<skill-class> ...`
- PhoneAI typography with `font-family:var(--phoneai-font-family)`
- Material card shape with border radius, border or tonal surface treatment,
  readable text hierarchy, and compact actions
- one HTML template must work in both light and dark mode; use PhoneAI theme
  variables such as `--phoneai-on-surface`, `--phoneai-on-surface-variant`,
  `--phoneai-primary`, `--phoneai-surface-container`, and
  `--phoneai-outline-variant`
- never hard-code text or monochrome icon `color`, `fill`, or `stroke` values;
  use `currentColor` for monochrome SVG, and add `data-phoneai-multicolor` only
  for intentionally multicolor SVG artwork
- mark semantic text with `data-phoneai-tone="secondary"`, `"primary"`,
  `"error"`, or `"on-primary"` so the host readability fallback preserves its
  intent in both themes
- HTML snippet only; no `html`, `body`, `doctype`, `script`, or external
  resources
- template fields use `{{field_name}}` placeholders
- use `{{field_name_url}}` for field values placed inside URI query/path
  positions, because the renderer URL-encodes the original `field_name`
- if the card needs user-entered content, use
  `<form method="GET" action="card-action://<action>">` with stable named
  inputs and hidden context fields; the submitted query is what the LLM sees
- if a button should directly open another app, use an Android URI or
  `intent://...` link such as `geo:...`, `tel:...`, `mailto:...`,
  `market:...`, or an app-specific scheme; this does not notify the LLM
- prefer `<a href="card-action://...">` for LLM actions and direct app links;
  use `<button type="submit">` only inside forms; never depend on JavaScript

Template files are registered by Base from this path:

```text
skills/<skill_name>/templates/<template_name>.html
```

For user-created skills, `create_skill` and `edit_skill_card_template` save the
same structure in Base private storage:

```text
user_skills/<skill_name>/templates/<template_name>.html
```

The registered `template_id` is always:

```text
<skill_name>/<template_name>
```

Base exposes the template as:

```text
skill://<skill_name>/templates/<template_name>.html
```

Base also lists all registered templates in:

```text
skill://templates/index.json
```

After a template create, update, or delete tool returns
`templates_changed=true`, the Agent refreshes this index and rebuilds the
`show_template_card` schema. Use the returned `template_id` only after that
refresh point.

## Skill And Template Maintenance

For user-created skills, maintenance tools are split by scope:

- Use `edit_skill_card_template(action="create")` to add a card template to an
  existing user skill.
- Use `edit_skill_card_template(action="update")` with exact `old_text` and
  `new_text` to change a card template.
- Use `edit_skill_card_template(action="delete")` to delete only one card
  template.
- Use `delete_skill(confirm_delete=true)` only when the user explicitly wants
  to delete the whole user-created skill, including `skill.md`, logic notes,
  and all templates.

Never attempt to delete or edit built-in APK skills at runtime. Built-in skill
changes require a code/assets change and app rebuild.

## Failure Handling

Describe expected failures and recovery behavior:

- missing permission
- empty result
- malformed data
- tool/network error
- user cancellation

Never hide uncertainty. Tell the user what was attempted and what can be tried
next.

## Output Contract

Specify the final response shape. Include whether the assistant should:

- answer in plain text
- show a card
- cite tool evidence
- save or update local state
- stop after a silent success

## Safety And Boundaries

List actions that require explicit confirmation, privacy-sensitive data that
must stay local, and any tool calls the assistant must avoid unless the user
asks directly.

## Maintenance Notes

- Keep the skill focused on one job.
- Prefer existing PhoneAI tools and skills over inventing new behavior.
- If native Android behavior is required, create a code change in Base/MCP
  first, then document it here.
