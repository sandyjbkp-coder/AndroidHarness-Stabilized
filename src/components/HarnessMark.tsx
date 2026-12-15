import React from 'react';

export const HarnessMark: React.FC<{ size?: number }> = ({ size = 36 }) => (
  <div
    style={{ width: size, height: size }}
    className="rounded-xl bg-[#0B57D0] text-white flex items-center justify-center shrink-0 shadow-sm"
    aria-hidden="true"
  >
    <svg
      width={Math.round(size * 0.56)}
      height={Math.round(size * 0.56)}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2.1"
      strokeLinecap="round"
      strokeLinejoin="round"
    >
      <path d="M5 7l5 5-5 5" />
      <path d="M12 17h7" />
      <rect x="2" y="3" width="20" height="18" rx="3" strokeOpacity="0.45" />
    </svg>
  </div>
);
