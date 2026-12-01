import type { Metadata } from "next";
import { Geist, Geist_Mono } from "next/font/google";
import "./globals.css";

const geistSans = Geist({
  variable: "--font-geist-sans",
  subsets: ["latin"],
});

const geistMono = Geist_Mono({
  variable: "--font-geist-mono",
  subsets: ["latin"],
});

const siteUrl =
  process.env.URL ||
  process.env.NEXT_PUBLIC_SITE_URL ||
  "https://otakuversehub.netlify.app";

export const metadata: Metadata = {
  metadataBase: new URL(siteUrl),
  title: "OtakuVerse — Animes & Mangás",
  description:
    "Explore animes e mangás em um só lugar: busca, catálogo, episódios, leitor de mangás com downloads offline. Integrado com as APIs públicas do MangaDex e Otakulogia.",
  keywords: ["anime", "mangá", "otaku", "MangaDex", "streaming", "leitor", "offline"],
  manifest: "/manifest.webmanifest",
  icons: {
    icon: "/icons/icon-192.png",
    apple: "/icons/apple-touch-icon.png",
  },
  appleWebApp: {
    capable: true,
    title: "OtakuVerse",
    statusBarStyle: "black-translucent",
  },
};

export const viewport = {
  themeColor: "#09090b",
  width: "device-width",
  initialScale: 1,
  viewportFit: "cover",
} as const;

export default function RootLayout({
  children,
}: Readonly<{
  children: React.ReactNode;
}>) {
  return (
    <html lang="pt-BR" className="dark" suppressHydrationWarning>
      <body
        className={`${geistSans.variable} ${geistMono.variable} antialiased bg-background text-foreground`}
      >
        <script
          dangerouslySetInnerHTML={{
            __html: `try{var t=JSON.parse(localStorage.getItem("otv:theme:v1")||"null");var h=document.documentElement;if(t==="light"){h.classList.remove("dark","amoled");}else if(t==="amoled"){h.classList.add("dark","amoled");}}catch(_){}`,
          }}
        />
        {children}
        <script
          dangerouslySetInnerHTML={{
            __html: `if ("serviceWorker" in navigator) window.addEventListener("load", () => navigator.serviceWorker.register("/sw.js").catch(() => {}));`,
          }}
        />
      </body>
    </html>
  );
}
