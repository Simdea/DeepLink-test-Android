import { useEffect, useState } from "react";
import QRCode from "qrcode";

interface QrCodeSvgProps {
  value: string;
  size?: number;
  alt?: string;
}

export function QrCodeSvg({ value, size = 160, alt }: QrCodeSvgProps) {
  const [src, setSrc] = useState<string>("");

  useEffect(() => {
    let cancelled = false;
    QRCode.toString(value, { type: "svg", margin: 1, width: size })
      .then((svg) => {
        if (!cancelled) {
          setSrc(`data:image/svg+xml;utf8,${encodeURIComponent(svg)}`);
        }
      })
      .catch(() => {
        if (!cancelled) {
          setSrc("");
        }
      });
    return () => {
      cancelled = true;
    };
  }, [value, size]);

  if (!src) {
    return (
      <div className="qr-placeholder" style={{ width: size, height: size }}>
        Generating QR…
      </div>
    );
  }

  return (
    <img
      src={src}
      alt={alt ?? `QR code for ${value}`}
      width={size}
      height={size}
      className="qr-image"
    />
  );
}
