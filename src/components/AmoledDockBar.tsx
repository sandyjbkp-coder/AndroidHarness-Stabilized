import React from 'react';
import {
  Folder,
  MessageSquare,
  PlugZap,
  Settings,
  Terminal,
} from 'lucide-react';
import { useHarness } from '../store/HarnessContext';

export const AmoledDockBar: React.FC = () => {
  const { routeState, navigate, openChat, connectors } = useHarness();
  const current = routeState.route;
  const connectedCount = connectors.filter((c) => c.isConnected).length;

  const showDock =
    current === 'chat' ||
    current === 'files' ||
    current === 'terminal' ||
    current === 'connectors' ||
    current === 'settings';

  if (!showDock) return null;

  const items = [
    {
      id: 'chat',
      label: 'Chat',
      icon: MessageSquare,
      selected: current === 'chat',
      onClick: () => openChat(null),
    },
    {
      id: 'connectors',
      label: 'Connectors',
      icon: PlugZap,
      selected: current === 'connectors',
      badge: connectedCount > 0 ? connectedCount : undefined,
      onClick: () => navigate({ route: 'connectors' }),
    },
    {
      id: 'files',
      label: 'Files',
      icon: Folder,
      selected: current === 'files',
      onClick: () => navigate({ route: 'files' }),
    },
    {
      id: 'terminal',
      label: 'Terminal',
      icon: Terminal,
      selected: current === 'terminal',
      onClick: () => navigate({ route: 'terminal' }),
    },
    {
      id: 'settings',
      label: 'Settings',
      icon: Settings,
      selected: current === 'settings',
      onClick: () => navigate({ route: 'settings' }),
    },
  ];

  return (
    <div className="px-4 py-2.5 flex justify-center shrink-0">
      <nav
        aria-label="Quick dock"
        className="w-full max-w-2xl h-[60px] rounded-[28px] bg-black border border-[#21262D] shadow-lg px-2 flex items-center justify-around"
      >
        {items.map((item) => {
          const Icon = item.icon;
          return (
            <button
              key={item.id}
              type="button"
              onClick={item.onClick}
              className="relative flex flex-col items-center justify-center px-3 py-1.5 rounded-2xl transition-colors hover:bg-white/5 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[#00E5A3] whitespace-nowrap shrink-0"
            >
              <div className="relative">
                <Icon
                  className="w-5 h-5"
                  style={{ color: item.selected ? '#00E5A3' : '#8B949E' }}
                />
                {item.badge !== undefined && (
                  <span className="absolute -top-1.5 -right-2.5 min-w-[16px] h-4 px-1 rounded-full bg-[#38BDF8] text-black text-[9px] font-bold flex items-center justify-center tabular-nums">
                    {item.badge}
                  </span>
                )}
              </div>
              <span
                className="text-[10px] mt-0.5 font-medium"
                style={{ color: item.selected ? '#00E5A3' : '#8B949E' }}
              >
                {item.label}
              </span>
            </button>
          );
        })}
      </nav>
    </div>
  );
};
