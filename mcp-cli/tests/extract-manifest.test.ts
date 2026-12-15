import { mkdtemp, mkdir, rm, writeFile } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { afterEach, describe, expect, it } from "vitest";
import { DeepLinkBundleV2Schema } from "../src/schema/collection.js";
import { extractManifestDeeplinks } from "../src/tools/extract-manifest-deeplinks.js";

const tempDirs: string[] = [];

afterEach(async () => {
  while (tempDirs.length > 0) {
    const dir = tempDirs.pop()!;
    await rm(dir, { recursive: true, force: true });
  }
});

describe("extractManifestDeeplinks", () => {
  it("extracts AndroidManifest.xml, navigation graph XML, and Info.plist into valid v2 bundle", async () => {
    const tmp = await mkdtemp(path.join(os.tmpdir(), "dl-extract-"));
    tempDirs.push(tmp);

    const mainDir = path.join(tmp, "app/src/main");
    const navDir = path.join(mainDir, "res/navigation");
    const iosDir = path.join(tmp, "iosApp");
    await mkdir(navDir, { recursive: true });
    await mkdir(iosDir, { recursive: true });

    await writeFile(
      path.join(mainDir, "AndroidManifest.xml"),
      `<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.example.shop">
  <application>
    <activity android:name=".MainActivity" android:exported="true">
      <intent-filter android:autoVerify="true">
        <action android:name="android.intent.action.VIEW" />
        <category android:name="android.intent.category.DEFAULT" />
        <category android:name="android.intent.category.BROWSABLE" />
        <data android:scheme="https" android:host="shop.example.com" android:pathPrefix="/product" />
      </intent-filter>
      <intent-filter>
        <action android:name="android.intent.action.VIEW" />
        <category android:name="android.intent.category.DEFAULT" />
        <category android:name="android.intent.category.BROWSABLE" />
        <data android:scheme="shopapp" android:host="cart" />
      </intent-filter>
    </activity>
  </application>
</manifest>`,
      "utf8",
    );

    await writeFile(
      path.join(navDir, "nav_graph.xml"),
      `<?xml version="1.0" encoding="utf-8"?>
<navigation xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:app="http://schemas.android.com/apk/res-auto">
  <fragment android:id="@+id/productDetailFragment">
    <deepLink app:uri="https://shop.example.com/item/{itemId}?ref={source}" />
  </fragment>
</navigation>`,
      "utf8",
    );

    await writeFile(
      path.join(iosDir, "Info.plist"),
      `<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleURLTypes</key>
  <array>
    <dict>
      <key>CFBundleURLSchemes</key>
      <array>
        <string>shopapp</string>
      </array>
    </dict>
  </array>
</dict>
</plist>`,
      "utf8",
    );

    const res = await extractManifestDeeplinks({ projectPath: tmp });

    expect(res.summary.manifestFilesScanned).toHaveLength(1);
    expect(res.summary.navGraphFilesScanned).toHaveLength(1);
    expect(res.summary.infoPlistFilesScanned).toHaveLength(1);
    expect(res.summary.totalLinksExtracted).toBe(4);

    // Must conform strictly to DeepLinkBundleV2Schema
    const validated = DeepLinkBundleV2Schema.parse(res.bundle);
    const uris = validated.collections.flatMap((c) => c.items.map((i) => i.uri));
    expect(uris).toContain("https://shop.example.com/product/item");
    expect(uris).toContain("shopapp://cart");
    expect(uris).toContain("https://shop.example.com/item/{{itemId}}?ref={{source}}");
    expect(uris).toContain("shopapp://");
    expect(
      validated.environments[0]?.variables.map((v) => v.key),
    ).toEqual(expect.arrayContaining(["pkg", "host", "itemId", "source"]));
  });
});
