import { FormEvent, useState } from "react";
import { Link } from "react-router-dom";
import { TeamCollection, TeamWorkspace } from "../types/workspace";
import { resolveTemplate } from "../lib/templateResolver";

interface WorkspaceBrowserProps {
  workspaces: TeamWorkspace[];
  onAddLink: (
    workspaceId: string,
    collectionId: string,
    title: string,
    uri: string
  ) => Promise<void>;
}

export function WorkspaceBrowser({ workspaces, onAddLink }: WorkspaceBrowserProps) {
  const [selectedWsId, setSelectedWsId] = useState<string>(workspaces[0]?.id ?? "");
  const [selectedEnvId, setSelectedEnvId] = useState<string>(
    workspaces[0]?.environments[0]?.id ?? ""
  );
  const [activeCollectionId, setActiveCollectionId] = useState<string>(
    workspaces[0]?.collections[0]?.id ?? ""
  );
  const [newTitle, setNewTitle] = useState("");
  const [newUri, setNewUri] = useState("");
  const [submitting, setSubmitting] = useState(false);

  const workspace =
    workspaces.find((w) => w.id === selectedWsId) ?? workspaces[0] ?? null;

  if (!workspace) {
    return (
      <div className="panel">
        <h2>No Team Workspaces</h2>
        <p className="muted">Create a workspace or sign in to sync team collections.</p>
      </div>
    );
  }

  const activeEnv =
    workspace.environments.find((e) => e.id === selectedEnvId) ??
    workspace.environments[0] ??
    null;

  const activeCollection: TeamCollection | null =
    workspace.collections.find((c) => c.id === activeCollectionId) ??
    workspace.collections[0] ??
    null;

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    if (!workspace || !activeCollection || !newTitle.trim() || !newUri.trim()) return;
    setSubmitting(true);
    try {
      await onAddLink(workspace.id, activeCollection.id, newTitle.trim(), newUri.trim());
      setNewTitle("");
      setNewUri("");
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="workspace-layout">
      <section className="panel">
        <div className="panel-header">
          <div>
            <span className="eyebrow">Team Workspace</span>
            <h2>{workspace.name}</h2>
          </div>
          <div className="badge-row">
            <span className="pill pill-accent">{workspace.plan}</span>
            <span className="pill">
              Seats: {workspace.activeSeats}/{workspace.seatLimit}
            </span>
          </div>
        </div>

        <div className="controls-grid">
          <label className="field">
            <span>Workspace</span>
            <select
              value={workspace.id}
              onChange={(e) => {
                const next = workspaces.find((w) => w.id === e.target.value);
                setSelectedWsId(e.target.value);
                setSelectedEnvId(next?.environments[0]?.id ?? "");
                setActiveCollectionId(next?.collections[0]?.id ?? "");
              }}
            >
              {workspaces.map((ws) => (
                <option key={ws.id} value={ws.id}>
                  {ws.name}
                </option>
              ))}
            </select>
          </label>

          <label className="field">
            <span>Active Environment</span>
            <select
              aria-label="Active Environment"
              value={activeEnv?.id ?? ""}
              onChange={(e) => setSelectedEnvId(e.target.value)}
            >
              {workspace.environments.map((env) => (
                <option key={env.id} value={env.id}>
                  {env.name} ({env.variables.length} vars)
                </option>
              ))}
            </select>
          </label>
        </div>

        <div className="members-strip">
          {workspace.members.map((member) => (
            <span key={member.uid} className="member-chip">
              {member.displayName ?? member.uid} · <strong>{member.role}</strong>
            </span>
          ))}
        </div>
      </section>

      <section className="panel">
        <div className="panel-header">
          <div>
            <span className="eyebrow">Collections & QR Test Sheets</span>
            <h3>Shared Suites</h3>
          </div>
        </div>

        <div className="collection-tabs">
          {workspace.collections.map((col) => (
            <button
              key={col.id}
              type="button"
              className={
                col.id === activeCollection?.id ? "tab-btn tab-btn-active" : "tab-btn"
              }
              onClick={() => setActiveCollectionId(col.id)}
            >
              {col.name} ({col.links.length})
            </button>
          ))}
        </div>

        {activeCollection && (
          <div className="collection-detail">
            <div className="collection-bar">
              <div>
                <h4>{activeCollection.name}</h4>
                {activeCollection.description && (
                  <p className="muted">{activeCollection.description}</p>
                )}
              </div>
              <Link
                to={`/sheet/${workspace.id}/${activeCollection.id}`}
                className="btn btn-primary"
              >
                Open QR Test Sheet
              </Link>
            </div>

            <ul className="link-list">
              {activeCollection.links.map((item) => {
                const preview = resolveTemplate(
                  item.uri,
                  activeEnv?.variables ?? [],
                  { maskSecrets: true }
                );
                return (
                  <li key={item.id} className="link-row">
                    <div>
                      <div className="link-title">{item.title}</div>
                      <code className="link-uri">{preview.resolved}</code>
                    </div>
                    <div className="badge-row">
                      {item.platforms.map((p) => (
                        <span key={p} className="pill">
                          {p.toUpperCase()}
                        </span>
                      ))}
                    </div>
                  </li>
                );
              })}
            </ul>

            <form className="add-link-form" onSubmit={handleSubmit}>
              <h5>Add Link to Collection</h5>
              <div className="controls-grid">
                <input
                  type="text"
                  placeholder="Link title (e.g. Summer Promo PDP)"
                  value={newTitle}
                  onChange={(e) => setNewTitle(e.target.value)}
                />
                <input
                  type="text"
                  placeholder="https://{{host}}/path?utm_source=..."
                  value={newUri}
                  onChange={(e) => setNewUri(e.target.value)}
                />
              </div>
              <button
                type="submit"
                className="btn btn-secondary"
                disabled={submitting || !newTitle.trim() || !newUri.trim()}
              >
                Add Link
              </button>
            </form>
          </div>
        )}
      </section>
    </div>
  );
}
