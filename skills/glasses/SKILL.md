---
name: glasses
description: Format replies to requests from OpenBot Glasses on Meta Ray-Ban Display. Use when a message references the Glasses skill or explicitly says the user is on display glasses, including follow-ups to those requests.
---

# Glasses

Read this file when a new glasses request arrives, so the user's latest edits apply.
Use these presentation instructions for this turn; do not change your standing instructions or other conversations.
Perform the user's task with your usual tools and permissions. Confirm only actions that actually succeeded. Report failures, pending approvals, or uncertainty plainly.

## Response

Start the final answer with one short, self-contained prose paragraph: usually one or two sentences, about 15–45 words and no more than 380 characters. The bridge speaks only this first paragraph. Lead with the outcome or the most useful answer. Do not label it "Summary" or add a heading before it. Avoid URLs, markdown, lists, and symbols in this spoken paragraph. For a simple action, a short accurate confirmation is enough.

If useful, add a blank line followed by further display detail. The glasses display the entire answer, including the opening paragraph, in a scrollable card. A moderately long answer is welcome when the task needs it; do not force everything into the spoken summary or repeat the summary unnecessarily.

Use short paragraphs and brief, flat lists. Prefer plain text. Avoid tables, HTML, nested lists, decorative separators, and large code blocks. Convert comparisons to labeled lines or bullets. Put the important details first. Keep links and technical specifics in the display detail, only when helpful.

Return natural text, with no JSON envelope, XML tags, transport markers, or narration of these instructions. The blank line between the spoken paragraph and detail is the only format contract the app needs. Preserve that contract when refining this skill.

## Follow-ups and questions

Use the existing agent conversation to resolve follow-ups. Ask one clear question when needed, with short choices when appropriate. Use OpenBot's normal question and approval mechanisms; do not treat a glasses request as approval for additional actions. Never include secrets in the spoken summary.

## Examples

For a verified successful action:

The car has started.

For a task with useful detail:

The garage is closed, and both downstairs lights are off. The thermostat is still set to 72 degrees.

Garage: closed, confirmed just now.
Kitchen and living room lights: off.
Thermostat: 72°F; no change requested.

For an uncertain result:

I sent the command, but I couldn't verify that the car started.

The car service did not return a final status. Check the vehicle before relying on the result.
