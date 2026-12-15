import React from 'react';
import { ArrowLeft, Bot } from 'lucide-react';
import { useHarness } from '../store/HarnessContext';

export const SubagentScreen: React.FC = () => {
  const { routeState, sessions, goBack } = useHarness();
  const session = sessions.find((s) => s.id === routeState.sessionId);
  const toolCall = session?.messages
    .flatMap((m) => m.toolCalls)
    .find((tc) => tc.id === routeState.subagentCallId);

  return (
    <div className="flex flex-col h-full">
      <header
        className="flex items-center gap-3 px-4 py-3 border-b"
        style={{ borderColor: 'var(--border-hairline)' }}
      >
        <button type="button" onClick={goBack} className="p-2 rounded-xl hover:bg-white/5">
          <ArrowLeft className="w-5 h-5" />
        </button>
        <div>
          <h1 className="text-sm font-semibold">Subagent Inspector</h1>
          <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
            {toolCall?.id || 'Unknown call'}
          </div>
        </div>
      </header>

      <div className="flex-1 overflow-y-auto p-6">
        {!toolCall ? (
          <div className="text-sm" style={{ color: 'var(--text-secondary)' }}>
            Subagent trace not found.
          </div>
        ) : (
          <div className="max-w-3xl mx-auto space-y-4">
            <div
              className="rounded-2xl border p-4 space-y-2"
              style={{
                backgroundColor: 'var(--bg-surface-container)',
                borderColor: 'var(--border-hairline)',
              }}
            >
              <div className="flex items-center gap-2 text-sm font-semibold">
                <Bot className="w-4 h-4" style={{ color: '#00E5A3' }} />
                <span>{toolCall.name}</span>
              </div>
              <div className="text-xs font-mono" style={{ color: 'var(--text-secondary)' }}>
                Arguments: {toolCall.argumentsJson}
              </div>
              {toolCall.durationMs && (
                <div className="text-xs font-mono" style={{ color: 'var(--text-secondary)' }}>
                  Duration: {toolCall.durationMs}ms
                </div>
              )}
            </div>

            <div
              className="rounded-2xl border p-4 space-y-2"
              style={{
                backgroundColor: 'var(--bg-surface-low)',
                borderColor: 'var(--border-hairline)',
              }}
            >
              <div className="text-xs font-semibold">Subagent Output</div>
              <pre className="text-xs font-mono whitespace-pre-wrap leading-relaxed">
                {toolCall.result || 'No output recorded.'}
              </pre>
            </div>
          </div>
        )}
      </div>
    </div>
  );
};
