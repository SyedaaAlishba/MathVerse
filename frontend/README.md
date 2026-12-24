# MathVerse Frontend

React + TypeScript + Vite + Tailwind CSS application for MathVerse (Team & Admin interfaces).

## Directory Layout

- `public/` — Static public assets served verbatim
- `src/api/` — Backend HTTP client and API integration modules
- `src/assets/` — Bundled images, icons, and fonts
- `src/components/` — Reusable UI (`ui/`), shared (`common/`), `team/`, and `admin/` components
- `src/config/` — Frontend runtime configuration and constants
- `src/context/` — React context providers and global state
- `src/features/` — Domain feature modules (`auth`, `competition`, `rounds`, `questions`, `submissions`, `leaderboard`, `qualifications`, `super-over`, `teams`, `admin`)
- `src/hooks/` — Custom React hooks
- `src/layouts/` — Page layout shells (Team, Admin, Public/Auth)
- `src/pages/` — Route-level page components (`team/`, `admin/`, `public/`)
- `src/routes/` — Application routing and route guards
- `src/styles/` — Global and Tailwind CSS styles
- `src/types/` — Shared TypeScript interfaces and types
- `src/utils/` — Pure helper and formatting utilities
- `tests/` — Automated frontend tests (`setup/`, `unit/`, `components/`)
