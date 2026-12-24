import { BrowserRouter, Route, Routes } from 'react-router-dom';
import { AppLayout } from './layouts/AppLayout';
import { AdminLayout } from './layouts/AdminLayout';
import { AdminDashboardPage } from './pages/admin/AdminDashboardPage';
import { AdminLeaderboardPage } from './pages/admin/AdminLeaderboardPage';
import { AdminPlaceholderPage } from './pages/admin/AdminPlaceholderPage';
import { AdminSuperOverPage } from './pages/admin/AdminSuperOverPage';
import { AdminTeamsPage } from './pages/admin/AdminTeamsPage';
import { AdminCompetitionsPage } from './pages/admin/AdminCompetitionsPage';
import { AdminQuestionsPage } from './pages/admin/AdminQuestionsPage';
import { AdminResultsPage } from './pages/admin/AdminResultsPage';
import { AdminMonitoringPage } from './pages/admin/AdminMonitoringPage';
import { LoginPage } from './pages/public/LoginPage';
import { NotFoundPlaceholderPage } from './pages/public/NotFoundPlaceholderPage';
import { AwaitingRoomPage } from './pages/team/AwaitingRoomPage';
import { CompetitionPage } from './pages/team/CompetitionPage';
import { TeamResultsPage } from './pages/team/TeamResultsPage';
import { TeamLeaderboardPage } from './pages/team/TeamLeaderboardPage';
import { TeamSuperOverPage } from './pages/team/TeamSuperOverPage';

export default function App() {
  return (
    <BrowserRouter>
      <Routes>
        <Route element={<AppLayout />}>
          <Route path="/" element={<LoginPage />} />
          <Route path="/admin" element={<AdminLayout />}>
            <Route index element={<AdminDashboardPage />} />
            <Route path="teams" element={<AdminTeamsPage />} />
            <Route path="competitions" element={<AdminCompetitionsPage />} />
            <Route path="questions" element={<AdminQuestionsPage />} />
            <Route path="results" element={<AdminResultsPage />} />
            <Route path="leaderboard" element={<AdminLeaderboardPage />} />
            <Route path="monitoring" element={<AdminMonitoringPage />} />
            <Route path="super-over" element={<AdminSuperOverPage />} />
            <Route path="*" element={<AdminPlaceholderPage />} />
          </Route>
          <Route path="/team/competition" element={<CompetitionPage />} />
          <Route path="/team/super-over" element={<TeamSuperOverPage />} />
          <Route path="/team/results" element={<TeamResultsPage />} />
          <Route path="/team/leaderboard" element={<TeamLeaderboardPage />} />
          <Route path="/team/*" element={<AwaitingRoomPage />} />
          <Route path="*" element={<NotFoundPlaceholderPage />} />
        </Route>
      </Routes>
    </BrowserRouter>
  );
}