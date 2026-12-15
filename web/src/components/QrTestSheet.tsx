import { useState } from "react";
import { Link, useParams } from "react-router-dom";
import { TeamWorkspace } from "../types/workspace";
import {
  buildDeepLinkTesterUri,
  buildSheetImportUri,
  extractUtmParams,
  resolveTemplate,
} from "../lib/templateResolver";
import { QrCodeSvg } from "./QrCodeSvg";

interface QrTestSheetProps {
  workspaces: TeamWorkspace[];
}

export function QrTestSheet({ workspaces }: QrTestSheetProps) {
  const { workspaceId, collectionId } = useParams<{
    workspaceId: string;
    collectionId: string;
  }>();

  const workspace = workspaces.find((w) => w.id === workspaceId) ?? null;
  const collection =
    workspace?.collections.find((c) => c.id === collectionId) ?? null;

  const [selectedEnvId, setSelectedEnvId] = useState<string>(
    workspace?.environments[0]?.id ?? ""
  );
  const [revealSecrets, setRevealSecrets] = useState(false);
  const [copiedId, setCopiedId] = useState<string | null>(null);

  if (!workspace || !collection) {
    return (
      <div className="panel">
        <h2>Test Sheet Not Found</h2>
        <p className="muted">
          Could not locate collection <code>{collectionId}</code> in workspace{" "}
          <code>{workspaceId}</code>.
        </p>
        <Link to="/" className="btn btn-secondary">
          Back to Workspaces
        </Link>
      </div>
    );
  }

  const activeEnv =
    workspace.environments.find((e) => e.id === selectedEnvId) ??
    workspace.environments[0] ??
    null;

  const sheetImportDeepLink = buildSheetImportUri(workspace.id, collection.id);

  const handleCopy = async (id: string, text: string) => {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(text);
    }
    setCopiedId(id);
    setTimeout(() => setCopiedId(null), 1800);
  };

  return (
    <div className="sheet-container">
      <header className="panel sheet-header">
        <div>
          <span className="eyebrow">
            Shareable QA & Marketing QR Test Sheet · {workspace.name}
          </span>
          <h2>{collection.name}</h2>
          {collection.description && <p className="muted">{collection.description}</p>}
        </div>

        <div className="sheet-actions">
          <a href={sheetImportDeepLink} className="btn btn-primary">
            Open in DeepLink Tester
          </a>
          <button
            type="button"
            className="btn btn-secondary"
            onClick={() => handleCopy("sheet", window.location.href)}
          >
            {copiedId === "sheet" ? "Copied Sheet URL" : "Copy Share Link"}
          </button>
          <Link to="/" className="btn btn-ghost">
            All Workspaces
          </Link>
        </div>

        <div className="controls-grid">
          <label className="field">
            <span>Target Environment</span>
            <select
              aria-label="Target Environment"
              value={activeEnv?.id ?? ""}
              onChange={(e) => setSelectedEnvId(e.target.value)}
            >
              {workspace.environments.map((env) => (
                <option key={env.id} value={env.id}>
                  {env.name}
                </option>
              ))}
            </select>
          </label>

          <label className="checkbox-field">
            <input
              type="checkbox"
              checked={revealSecrets}
              onChange={(e) => setRevealSecrets(e.target.checked)}
            />
            <span>Include secret variables in QR payloads</span>
          </label>
        </div>
      </header>

      <div className="qr-grid">
        {collection.links.map((item) => {
          const resolved = resolveTemplate(item.uri, activeEnv?.variables ?? [], {
            maskSecrets: !revealSecrets,
          });
          const utmParams = extractUtmParams(resolved.resolved);
          const openInAppUri = buildDeepLinkTesterUri(resolved.resolved);

          return (
            <article key={item.id} className="qr-card">
              <div className="qr-card-top">
                <QrCodeSvg
                  value={resolved.resolved}
                  size={156}
                  alt={`QR code for ${item.title}`}
                />
              </div>

              <div className="qr-card-body">
                <h3>{item.title}</h3>
                {item.notes && <p className="muted small">{item.notes}</p>}
                <code className="qr-uri">{resolved.resolved}</code>

                {resolved.missingKeys.length > 0 && (
                  <p className="warn-text">
                    Missing variables: {resolved.missingKeys.join(", ")}
                  </p>
                )}

                {utmParams.length > 0 && (
                  <div className="badge-row">
                    {utmParams.map((u) => (
                      <span key={`${u.key}-${u.value}`} className="pill">
                        {u.key}={u.value}
                      </span>
                    ))}
                  </div>
                )}

                <div className="qr-card-actions">
                  <a href={openInAppUri} className="btn btn-primary btn-sm">
                    Open in DeepLink Tester
                  </a>
                  <button
                    type="button"
                    className="btn btn-secondary btn-sm"
                    onClick={() => handleCopy(item.id, resolved.resolved)}
                  >
                    {copiedId === item.id ? "Copied" : "Copy URI"}
                  </button>
                </div>
              </div>
            </article>
          );
        })}
      </div>
    </div>
  );
}
