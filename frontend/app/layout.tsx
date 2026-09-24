import type { Metadata } from "next";
import Link from "next/link";
import "./globals.css";

export const metadata: Metadata = {
  title: "SentinelPay Operations Console",
  description:
    "Local development console for SentinelPay. Shows test data only; never renders keys or credentials.",
};

export default function RootLayout({
  children,
}: Readonly<{
  children: React.ReactNode;
}>) {
  return (
    <html lang="en">
      <body>
        <header className="topbar">
          <strong>SentinelPay Ops</strong>
          <nav>
            <Link href="/">Payments</Link>
            <Link href="/reconciliation">Reconciliation</Link>
          </nav>
          <span className="notice">Local demo console — test data only</span>
        </header>
        <main className="content">{children}</main>
      </body>
    </html>
  );
}
