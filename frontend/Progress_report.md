# P5 Admin Question Management - Test Status Update

## Current Test Results
- **12 tests total**: 2 passed, 10 failed
- **Passing tests**: 
  - "renders without crashing and loads rounds from monitoring"
  - "shows competition context"
- **Failing tests**: 10 (see detailed errors below)

## Failure Analysis

### Type A: Text splitter issues with `screen.getByText()` (3 failures)
- "loads and navigates to a round" - `screen.findByText("Create question")` 
- "edit question view" - `screen.getByText("Select a question")`
- "prepared Super Over questions list" - `screen.getByText("Prepared questions")`

**Root cause**: jsdom splits text content into multiple DOM text nodes, and Testing Library's `screen.getByText()` matcher cannot match text split across multiple nodes.

**Component rendering**: The round paragraph `<p data-testid="round-info" role="paragraph">Round {round.roundNumber}</p>` renders "Round 1" with text nodes "Round " and "1" separated. Similarly, other text content may be split.

### Type B: Button accessible name mismatches (7 failures)
- "creates a new MAIN question" - `screen.getByRole("button", { name: "New question" })`
- "marks question READY" - `screen.getByRole("button", { name: "New question" })`
- "publishes main-round round start" - `screen.getByRole("button", { name: "Start round (publishes main questions)" })`
- "shows validation errors from backend" - `screen.getByRole("button", { name: "Validate round questions" })`
- "closes form and goes to view mode" - `screen.getByRole("button", { name: "New question" })`
- "archives a question" - `screen.getByRole("button", { name: "New question" })`

**Root cause**: The component buttons have `aria-label` attributes that set accessible names. The test queries expect specific names that may not match the aria-label values or jsdom calculates accessible names differently.

**Component rendering**: Buttons have `aria-label` attributes such as:
- `aria-label="New question"` on the New question button
- `aria-label="Validate round questions"` on the Validate button
- `aria-label="Start round"` on the Start round button

## Component Changes Made

### AdminQuestionsPage.tsx
1. Added `aria-label="Round {round.roundNumber}"` to round info paragraph
2. Added `<label>Question text<label>` wrapping the question text textarea
3. Added `aria-label` attributes to all action buttons:
   - Cancel: `aria-label="Cancel"`
   - Create question: `aria-label="Create question"`  
   - Mark READY: `aria-label="Mark READY"`
   - Validate round questions: `aria-label="Validate round questions"`
   - Start round: `aria-label="Start round"`
   - Publish selected: `aria-label="Publish selected"`
   - Archive: `aria-label="Archive"`
   - View details: `aria-label="View details"`

### test file fixes (already applied per PROGRESS.md)
- waitFor/toBeInTheDocument pattern fix
- "New question" button query fix
- "Create question" button query fix

## Missing: validateRoundQuestions mock export
The `validateRoundQuestions` function needs to be added to the `questionApi` mock in the test file.

## Next Steps for Full Test Pass
1. Fix text splitter issues - either modify component rendering or test queries
2. Fix button accessible name matching - ensure aria-labels match test expectations
3. Verify all 12 tests pass and production build works