import { Navigate, Route, Routes } from "react-router-dom";
import AppShell from "./components/AppShell";
import RequireAuth from "./auth/RequireAuth";
import LoginPage from "./pages/LoginPage";
import ReposPage from "./pages/ReposPage";
import RepoLayout from "./pages/RepoLayout";
import ChatPage from "./pages/ChatPage";
import TestsPage from "./pages/TestsPage";
import QualityPage from "./pages/QualityPage";
import FilesPage from "./pages/FilesPage";

export default function App() {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route
        element={
          <RequireAuth>
            <AppShell />
          </RequireAuth>
        }
      >
        <Route path="/" element={<ReposPage />} />
        <Route path="/repos/:repoId" element={<RepoLayout />}>
          <Route index element={<Navigate to="chat" replace />} />
          <Route path="chat" element={<ChatPage />} />
          <Route path="tests" element={<TestsPage />} />
          <Route path="quality" element={<QualityPage />} />
          <Route path="files" element={<FilesPage />} />
        </Route>
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}
