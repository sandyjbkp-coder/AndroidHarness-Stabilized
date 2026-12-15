import React from 'react';
import { HarnessProvider, useHarness } from './store/HarnessContext';
import { NavDrawer } from './components/NavDrawer';
import { AmoledDockBar } from './components/AmoledDockBar';
import { ChatScreen } from './screens/ChatScreen';
import { SetupScreen } from './screens/SetupScreen';
import { SubagentScreen } from './screens/SubagentScreen';
import {
  ChangesScreen,
  CodeEditorScreen,
  FilesScreen,
} from './screens/FilesScreens';
import {
  BuildTestScreen,
  TerminalScreen,
} from './screens/TerminalAndBuildScreens';
import { TerminalDeviceScreen } from './screens/TerminalDeviceScreen';
import { AutomationScreen } from './screens/AutomationScreen';
import { ConnectorsScreen } from './screens/ConnectorsScreen';
import { MarketingDashboardScreen } from './screens/MarketingDashboardScreen';
import {
  ProvidersScreen,
  SettingsScreen,
  SkillsScreen,
  StatsScreen,
} from './screens/SettingsAndSystemScreens';

const AppShell: React.FC = () => {
  const { routeState, activeWorkspace } = useHarness();

  const renderScreen = () => {
    switch (routeState.route) {
      case 'setup':
        return <SetupScreen />;
      case 'files':
        return <FilesScreen />;
      case 'viewer':
        return <CodeEditorScreen key={routeState.viewerPath || 'editor'} />;
      case 'changes':
        return <ChangesScreen />;
      case 'terminal':
        return <TerminalScreen />;
      case 'terminal-device':
        return <TerminalDeviceScreen />;
      case 'build-test':
        return <BuildTestScreen />;
      case 'automation':
        return <AutomationScreen />;
      case 'connectors':
        return <ConnectorsScreen />;
      case 'marketing':
        return <MarketingDashboardScreen />;
      case 'providers':
        return <ProvidersScreen />;
      case 'skills':
        return <SkillsScreen />;
      case 'stats':
        return <StatsScreen />;
      case 'settings':
        return <SettingsScreen />;
      case 'subagent':
        return <SubagentScreen />;
      case 'chat':
      default:
        return <ChatScreen />;
    }
  };

  return (
    <div
      className="h-screen w-screen flex overflow-hidden"
      style={{
        backgroundColor: 'var(--bg-canvas)',
        color: 'var(--text-primary)',
      }}
    >
      {routeState.route !== 'setup' && <NavDrawer />}

      <div className="flex-1 flex flex-col min-w-0 min-h-0">
        {activeWorkspace.kind === 'SSH' && routeState.route !== 'setup' && (
          <div
            className="px-4 py-1.5 text-[11px] font-mono border-b flex items-center justify-between shrink-0"
            style={{
              backgroundColor: 'var(--bg-surface-low)',
              borderColor: 'var(--border-hairline)',
              color: 'var(--accent-primary)',
            }}
          >
            <span>SSH Workspace · {activeWorkspace.displayPath}</span>
            <span>{activeWorkspace.sshHost}</span>
          </div>
        )}

        <main className="flex-1 min-h-0 overflow-hidden">{renderScreen()}</main>

        {routeState.route !== 'setup' && <AmoledDockBar />}
      </div>
    </div>
  );
};

export function App() {
  return (
    <HarnessProvider>
      <AppShell />
    </HarnessProvider>
  );
}

export default App;
