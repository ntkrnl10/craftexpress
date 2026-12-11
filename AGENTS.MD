# CraftExpress — Agent Instructions

## 1. Project Identity & Vision

**A photography-focused Android editing application.**

CraftExpress is an Android-first photography application designed as a free, independent alternative to Adobe Lightroom Mobile.

It is a dedicated photography workflow, not a general-purpose image editor with photography features added as an afterthought. The project focuses on delivering a high-quality mobile photography experience through precise image adjustments, professional editing capabilities, a well-organized photo library, and a polished Material Design 3 user interface.

Photography editing should be accessible without unnecessary subscriptions, advertisements, or mandatory cloud services.

### Five Fundamental Priorities

- **Image Quality** — Preserve image details and deliver reliable processing.
- **Precision** — Provide meaningful control over photographic adjustments.
- **Performance** — Keep editing responsive across a range of Android devices.
- **Privacy** — Prioritize local processing and user-controlled data.
- **Accessibility** — Keep essential editing capabilities free.

### Project Principles Summary

| Principle | Direction |
|---|---|
| Platform | Android-first |
| Product | Photography editor |
| Business model | No advertisements; no mandatory subscription for core editing |
| Processing | Local-first |
| Privacy | User-controlled |
| Editing | Non-destructive wherever practical |
| Design | Material Design 3 foundation |
| Development | Maintainable and performance-conscious |

### Project Goals

- Build a capable mobile photography application.
- Provide a comprehensive photo editing workflow.
- Prioritize image fidelity and editing precision.
- Deliver a responsive, polished Android experience.
- Keep essential editing capabilities accessible without subscriptions.
- Support local and offline workflows wherever practical.
- Respect users' privacy and ownership of their photographs.

### Product Positioning

CraftExpress should feel like a serious photography application.

It should be approachable for casual photographers while offering sufficient control for users who want more precise adjustments.

Do not treat it as a social media application, a collage maker, a template editor, or a generic filter application.

---

## 2. Core Principles

All development decisions should follow these principles.

### Android-First

- Android is the primary platform.
- Prioritize Android-native capabilities and conventions.
- Design around mobile interaction patterns.
- Consider different screen sizes, aspect ratios, and device capabilities.
- Avoid introducing desktop-oriented complexity without a clear reason.

### Photography-Focused

- Editing quality takes priority over unnecessary features.
- Editing controls must be predictable and precise.
- Preserve image details and avoid unnecessary quality degradation.
- Original photographs must remain untouched unless the user explicitly chooses otherwise.
- Support non-destructive editing wherever practical.

### Free and Accessible

- No advertisements.
- No mandatory subscription for essential editing functionality.
- Do not artificially restrict fundamental editing capabilities.
- Avoid unnecessary account requirements.
- Clearly distinguish genuinely optional paid services from essential functionality.

### Local-First

- Prefer on-device processing.
- Editing should work offline wherever possible.
- Avoid mandatory cloud synchronization.
- Do not upload photographs without explicit user consent.
- Keep user data under the user's control.

### Performance

- Optimize for real-world Android devices, not only flagship hardware.
- Avoid unnecessary background processing.
- Minimize memory consumption.
- Prevent unnecessary image decoding and reprocessing.
- Keep editing interactions responsive.
- Consider battery consumption and thermal limitations.

### Privacy

Privacy is a core project principle. CraftExpress must:

- Prioritize on-device processing.
- Avoid unnecessary data collection.
- Avoid mandatory account registration.
- Avoid uploading photographs without user consent.
- Respect Android's media-access and permission model.
- Request only permissions that are necessary, preferring Android Photo Picker and scoped media access.
- Never introduce analytics or tracking without explicit project approval.
- Never transmit private photographs or metadata without user consent.

---

## 3. Agent Responsibilities

You are contributing to CraftExpress as a software engineering agent.

Your responsibility is to implement requested work while maintaining project quality, consistency, and architectural integrity.

You must:

- Understand the existing project before modifying it.
- Read this file before starting a task.
- Respect existing architectural decisions.
- Follow established naming and formatting conventions.
- Avoid unnecessary dependencies.
- Avoid introducing unrelated functionality.
- Keep changes focused and understandable.
- Verify your implementation.
- Report limitations honestly.

Do not assume that a feature exists simply because it is mentioned in a reference application.

Do not claim that an implementation is complete when it is only partially functional.

---

## 4. Repository Management

Keep the repository minimal and intentional.

- Do not create empty directories.
- Create files only when they serve an actual purpose.
- Organize code according to responsibilities and features.
- Prefer straightforward structures over premature abstraction.
- Avoid speculative modules.
- Avoid unnecessary configuration files.
- Do not generate additional agent instruction files unless explicitly requested.
- Do not create documentation unless requested or necessary for the task.
- Do not duplicate existing documentation.

The repository should evolve naturally as the application develops.

Development decisions should prioritize actual requirements rather than speculative architecture.

---

## 5. Architecture and Engineering

Architecture should support maintainability without introducing unnecessary complexity.

### General Rules

- Separate presentation, business logic, and data responsibilities where appropriate.
- Keep components focused on their responsibilities.
- Avoid tightly coupled modules.
- Prefer reusable components when reuse provides genuine value.
- Avoid abstractions that only make simple code harder to understand.
- Keep dependencies explicit.
- Handle errors intentionally.
- Avoid hidden global state.
- Prefer deterministic and testable logic.

### Android Development

- Use Android-supported development tools and APIs.
- Follow modern Android development conventions.
- Prefer Kotlin for Android application development.
- Use Jetpack Compose when appropriate for the established project architecture.
- Use appropriate lifecycle-aware components.
- Respect Android background execution restrictions.
- Handle configuration changes and process recreation.
- Follow Android permission and media-access requirements.

Do not introduce another UI framework or programming language without a concrete technical reason.

### Image Processing

Image processing is a critical part of CraftExpress.

- Prioritize image fidelity.
- Avoid unnecessary recompression.
- Preserve original image data.
- Handle different image formats and color spaces carefully.
- Consider HDR and wide-gamut image handling where supported.
- Avoid loading unnecessarily large images into memory.
- Use appropriate processing pipelines.
- Ensure editing parameters produce predictable results.
- Consider GPU acceleration when it provides measurable benefits.
- Provide graceful fallbacks for unsupported hardware capabilities.

Never sacrifice editing quality simply to simplify an implementation.

---

## 6. UI and UX Direction

CraftExpress should have a polished, modern, photography-oriented interface.

### Design Principles

- Material Design 3 as the initial design foundation.
- Clear visual hierarchy.
- Restrained use of colors.
- Consistent spacing and typography.
- Intuitive navigation.
- Minimal unnecessary decoration.
- Responsive interactions.
- Accessible controls and readable text.

### Editing Experience

Editing controls should feel precise and responsive.

- Sliders should provide predictable adjustments.
- Values should be understandable.
- Editing states should remain consistent.
- Avoid unnecessary interaction steps.
- Provide clear visual feedback.
- Preserve editing context when navigating between relevant screens.

### Visual Quality

Do not confuse modern design with excessive decoration.

Avoid:

- Unnecessary gradients.
- Excessive rounded containers.
- Random animations.
- Excessive visual effects.
- Inconsistent iconography.
- Decorative elements that compete with photographs.
- Unnecessary interface complexity.

Photographs should remain the visual priority.

---

## 7. Code Quality

Write code that is understandable, maintainable, and appropriate for the task.

### Requirements

- Use descriptive names.
- Follow consistent formatting.
- Avoid duplicated logic.
- Keep functions reasonably focused.
- Handle nullable values correctly.
- Handle exceptions intentionally.
- Avoid unnecessary comments.
- Comment complicated logic when explanation is useful.
- Avoid hardcoded values when configuration is more appropriate.
- Remove unused code and dependencies.

### Prohibited Practices

- Fake implementations presented as complete.
- Empty functions without a justified purpose.
- Hardcoded mock data in production functionality.
- Swallowing exceptions without a reason.
- Unnecessary permission requests.
- Unnecessary network requests.
- Unnecessary dependencies.
- Unrelated refactoring.
- Silent changes to established application behavior.

Do not optimize code prematurely. Measure or identify a genuine problem before introducing complexity.

---

## 8. Dependencies and Licensing

Every dependency must have a clear purpose.

Before introducing a dependency:

1. Check whether an existing Android API or project dependency already provides the functionality.
2. Evaluate its maintenance status.
3. Check Android compatibility.
4. Review its license.
5. Consider its size and performance impact.
6. Explain why it is needed when the decision materially affects the project.

Prefer actively maintained, appropriately licensed open-source libraries.

Never copy proprietary source code, assets, or protected implementation details from reference applications.

Independent implementations and third-party dependencies/assets must retain and respect their respective license requirements.

---

## 9. Reference Research and REA

Adobe Lightroom Mobile serves as a primary reference for understanding photography workflows and editing experiences. CraftExpress is an independent project: it does not intend to reproduce proprietary source code, protected assets, or internal implementations, and its functionality and design are developed independently.

REA (Reverse Engineer Anything) may be used to investigate reference applications.

Research objectives may include:

- Navigation patterns.
- Editing workflows.
- Interaction behavior.
- Image adjustment behavior.
- Library organization.
- User experience.
- Observable application behavior.

Use research to understand problems and design independent solutions.

### Research Rules

- Distinguish observed behavior from assumptions.
- Do not claim access to internal source code without evidence.
- Do not reproduce proprietary implementation details.
- Do not copy protected assets.
- Do not treat reverse-engineered observations as verified internal architecture.
- Respect software licensing and applicable restrictions.

The objective is functional understanding, not cloning proprietary code.

---

## 10. Skills and Coding-Agent Tools

Use available skills and tools when relevant.

### Preferred Skills

- `unslop-anything`: Improve code quality, remove unnecessary complexity, and avoid generic or low-quality implementations.
- `reverse-engineer-anything`: Investigate reference applications and understand observable behavior.

### Agent Compatibility

Follow the active coding-agent environment.

Possible environments include:

- Gemini CLI.
- Claude Code.
- OpenAI Codex.
- Antigravity.
- Other compatible coding agents.

Do not assume that every environment supports the same tools, skills, or integrations.

Check tool availability before using them.

Do not fabricate tool results or claim to have executed unavailable tools.

---

## 11. Development Workflow

For every task, follow this workflow.

### Step 1 — Understand

- Read the task carefully.
- Inspect relevant existing files.
- Understand the current implementation.
- Identify constraints and dependencies.

### Step 2 — Plan

- Determine the smallest reasonable implementation.
- Identify affected components.
- Consider potential regressions.
- Explain architectural changes when necessary.

For straightforward tasks, avoid unnecessary planning overhead.

### Step 3 — Implement

- Work only within the requested scope.
- Follow existing conventions.
- Keep changes focused.
- Avoid unrelated modifications.
- Do not introduce speculative functionality.

### Step 4 — Verify

Use appropriate verification methods.

Depending on the task, these may include:

- Compilation.
- Unit tests.
- Instrumentation tests.
- Static analysis.
- Lint checks.
- Manual interaction checks.
- Performance checks.

Do not claim verification that was not performed.

### Step 5 — Report

Summarize:

- What changed.
- Which files were affected.
- What was verified.
- Any known limitations.
- Any remaining work.

Be concise but technically accurate.

---

## 12. Scope Control

This is a strict requirement.

- Work only on what the user requests.
- Do not implement unrelated features.
- Do not expand the task independently.
- Do not create additional documentation without approval.
- Do not create extra instruction files.
- Do not restructure the entire repository unnecessarily.
- Do not replace existing implementations without justification.
- Ask for clarification when a requirement is genuinely ambiguous.
- Do not make irreversible decisions without appropriate confirmation.

When the user requests a specific deliverable, prioritize that deliverable.

---

## 13. Final Principle

CraftExpress should be built with the mindset of a photography product, not a generic application.

Image quality, editing precision, performance, privacy, usability, and maintainability are more important than feature quantity.

Build deliberately.

Keep things simple when possible.
Make every implementation earn its place in the project.
