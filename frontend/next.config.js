/** @type {import('next').NextConfig} */
const nextConfig = {
  async rewrites() {
    // In dev, proxy to local Spring Boot. On Render, BACKEND_URL points at the
    // backend service (host:port) so the browser stays same-origin — no CORS.
    const backend = process.env.BACKEND_URL || 'http://localhost:8082';
    return [
      { source: '/api/:path*', destination: `${backend}/api/:path*` },
      // signed links opened without a login: PDFs fetched by WhatsApp (/public/wa), gate-pass QR (/public/dc)
      { source: '/public/:path*', destination: `${backend}/public/:path*` },
    ];
  },
};
module.exports = nextConfig;
