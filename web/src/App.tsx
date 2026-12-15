import { useEffect, useState } from "react";
import { BrowserRouter, Link, Route, Routes } from "react-router-dom";
import { loadWorkspaces, saveTeamLink } from "./lib/firebaseWorkspaceStore";
import { TeamWorkspace } from "./types/workspace";
import { WorkspaceBrowser } from "./components/WorkspaceBrowser";
import { QrTestSheet } from "./components/QrTestSheet";

export function AppRoutes({
  workspaces,
  onAddLink,
}: {
  workspaces: TeamWorkspace[];
  onAddLink: (
    workspaceId: string,
    collectionId: string,
    title: string,
    uri: string
  ) => Promise<void>;
}) {
  return (
    <div className="app-shell">
      <nav className="top-nav">
        <Link to="/" className="brand">
          DeepLink Tester <span className="brand-sub">Team Web</span>
        </Link>
        <div className="nav-links">
          <Link to="/">Workspaces</Link>
          {workspaces[0]?.collections[0] && (
            <Link to={`/sheet/${workspaces[0].id}/${workspaces[0].collections[0].id}`}>
              Sample QR Sheet
            </Link>
          )}
        </div>
      </nav>

      <main className="main-content">
        <Routes>
          <Route
            path="/"
            element={
              <WorkspaceBrowser workspaces={workspaces} onAddLink={onAddLink} />
            }
          />
          <Route
            path="/sheet/:workspaceId/:collectionId"
            element={<QrTestSheet workspaces={workspaces} />}
          />
        </Routes>
      </main>
    </div>
  );
}

export default function App() {
  const [workspaces, setWorkspaces] = useState<TeamWorkspace[]>([]);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    loadWorkspaces()
      .then((list) => setWorkspaces(list))
      .finally(() => setLoading(false));
  }, []);

  const handleAddLink = async (
    workspaceId: string,
    collectionId: string,
    title: string,
    uri: string
  ) => {
    const ws = workspaces.find((w) => w.id === workspaceId);
    const col = ws?.collections.find((c) => c.id === collectionId);
    if (!ws || !col) return;

    const updatedCollection = await saveTeamLink(
      workspaceId,
      collectionId,
      {
        id: `lnk-${Date.now()}`,
        title,
        uri,
        platforms: ["android", "ios"],
        updatedAt: Date.now(),
      },
      col
    );

    setWorkspaces((prev) =>
      prev.map((w) =>
        w.id === workspaceId
          ? {
              ...w,
              collections: w.collections.map((c) =>
                c.id === collectionId ? updatedCollection : c
              ),
            }
          : w
      )
    );
  };

  if (loading) {
    return <div className="loading">Loading Team Workspaces…</div>;
  }

  return (
    <BrowserRouter>
      <AppRoutes workspaces={workspaces} onAddLink={handleAddLink} />
    </BrowserRouter>
  );
}
