import { describe, expect, it, vi } from "vitest";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import {
  buildDeepLinkTesterUri,
  buildSheetImportUri,
  extractUtmParams,
  resolveTemplate,
} from "./lib/templateResolver";
import { WorkspaceBrowser } from "./components/WorkspaceBrowser";
import { QrTestSheet } from "./components/QrTestSheet";
import { TeamWorkspace } from "./types/workspace";

const SAMPLE_WORKSPACES: TeamWorkspace[] = [
  {
    id: "growth-mobile",
    name: "Growth & Lifecycle Team",
    plan: "TEAM",
    seatLimit: 10,
    activeSeats: 3,
    ownerUid: "owner-1",
    billingStatus: "ACTIVE",
    members: [
      { uid: "owner-1", displayName: "Alex", role: "OWNER", addedAtEpochMs: 1000 },
      { uid: "tester-1", displayName: "Sam", role: "TESTER", addedAtEpochMs: 2000 },
    ],
    environments: [
      {
        id: "staging",
        name: "Staging",
        updatedAt: 1000,
        variables: [
          { key: "host", value: "staging.shop.example.com", isSecret: false },
          { key: "api_key", value: "secret_12345", isSecret: true },
        ],
      },
      {
        id: "production",
        name: "Production",
        updatedAt: 1000,
        variables: [
          { key: "host", value: "shop.example.com", isSecret: false },
          { key: "api_key", value: "prod_secret", isSecret: true },
        ],
      },
    ],
    collections: [
      {
        id: "spring-campaign",
        name: "Spring Launch Campaign",
        description: "Marketing & QA deep link suite",
        updatedAt: 1000,
        links: [
          {
            id: "lnk-1",
            title: "Hero Sneaker PDP",
            uri: "https://{{host}}/p/99?key={{api_key}}&utm_source=qr_sheet&utm_campaign=spring",
            platforms: ["android", "ios"],
            updatedAt: 1000,
          },
        ],
      },
    ],
  },
];

describe("templateResolver & deep link builders", () => {
  it("resolves variables, dynamic tokens, and masks secrets by default", () => {
    const result = resolveTemplate(
      "https://{{host}}/auth?token={{api_key}}&ts={{$timestamp}}&id={{$uuid}}&missing={{nope}}",
      SAMPLE_WORKSPACES[0].environments[0].variables,
      { maskSecrets: true, nowMs: 1730000000000, uuid: "uuid-fixed" }
    );

    expect(result.resolved).toBe(
      "https://staging.shop.example.com/auth?token=***&ts=1730000000&id=uuid-fixed&missing={{nope}}"
    );
    expect(result.containsSecrets).toBe(true);
    expect(result.missingKeys).toEqual(["nope"]);
  });

  it("extracts UTM parameters and builds DeepLink Tester URIs", () => {
    const utms = extractUtmParams(
      "https://shop.example.com/p/99?utm_source=qr_sheet&utm_campaign=spring&foo=bar"
    );
    expect(utms).toEqual([
      { key: "utm_source", value: "qr_sheet" },
      { key: "utm_campaign", value: "spring" },
    ]);
    expect(buildDeepLinkTesterUri("https://shop.example.com/p/99")).toBe(
      "deeplinktester://open?url=https%3A%2F%2Fshop.example.com%2Fp%2F99"
    );
    expect(buildSheetImportUri("growth-mobile", "spring-campaign")).toBe(
      "deeplinktester://sheet?workspace=growth-mobile&collection=spring-campaign"
    );
  });
});

describe("WorkspaceBrowser", () => {
  it("renders workspace seat metadata, masks secrets in preview, and submits new links", async () => {
    const onAddLink = vi.fn().mockResolvedValue(undefined);
    render(
      <MemoryRouter>
        <WorkspaceBrowser workspaces={SAMPLE_WORKSPACES} onAddLink={onAddLink} />
      </MemoryRouter>
    );

    expect(
      screen.getByRole("heading", { name: "Growth & Lifecycle Team" })
    ).toBeInTheDocument();
    expect(screen.getByText("Seats: 3/10")).toBeInTheDocument();
    expect(
      screen.getByText(
        "https://staging.shop.example.com/p/99?key=***&utm_source=qr_sheet&utm_campaign=spring"
      )
    ).toBeInTheDocument();

    fireEvent.change(screen.getByPlaceholderText(/Link title/i), {
      target: { value: "Checkout Flow" },
    });
    fireEvent.change(screen.getByPlaceholderText(/https:\/\/\{\{host\}\}/i), {
      target: { value: "https://{{host}}/checkout" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Add Link" }));

    await waitFor(() => {
      expect(onAddLink).toHaveBeenCalledWith(
        "growth-mobile",
        "spring-campaign",
        "Checkout Flow",
        "https://{{host}}/checkout"
      );
    });
  });
});

describe("QrTestSheet", () => {
  it("renders QR codes, UTM badges, environment switching, and Open in DeepLink Tester button", async () => {
    render(
      <MemoryRouter initialEntries={["/sheet/growth-mobile/spring-campaign"]}>
        <Routes>
          <Route
            path="/sheet/:workspaceId/:collectionId"
            element={<QrTestSheet workspaces={SAMPLE_WORKSPACES} />}
          />
        </Routes>
      </MemoryRouter>
    );

    expect(screen.getByText("Spring Launch Campaign")).toBeInTheDocument();
    expect(screen.getByText("utm_source=qr_sheet")).toBeInTheDocument();
    expect(screen.getByText("utm_campaign=spring")).toBeInTheDocument();

    const qrImg = await screen.findByAltText("QR code for Hero Sneaker PDP");
    expect(qrImg).toHaveAttribute("src", expect.stringContaining("data:image/svg+xml"));

    const openButtons = screen.getAllByRole("link", {
      name: "Open in DeepLink Tester",
    });
    expect(openButtons[0]).toHaveAttribute(
      "href",
      "deeplinktester://sheet?workspace=growth-mobile&collection=spring-campaign"
    );

    fireEvent.change(screen.getByLabelText("Target Environment"), {
      target: { value: "production" },
    });
    expect(
      await screen.findByText(
        "https://shop.example.com/p/99?key=***&utm_source=qr_sheet&utm_campaign=spring"
      )
    ).toBeInTheDocument();
    await screen.findByAltText("QR code for Hero Sneaker PDP");
  });
});
