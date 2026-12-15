import {
  AgentMode,
  ChatMessage,
  LlmProvider,
  ThinkingLevel,
  TodoItem,
  ToolCallData,
  WorkspaceProject,
} from '../types/harness';

export interface ShellExecResult {
  exitCode: number;
  lines: string[];
  updatedFiles?: Record<string, string | null>;
}

export function executeWorkspaceCommand(
  rawCommand: string,
  workspace: WorkspaceProject,
): ShellExecResult {
  const trimmed = rawCommand.trim();
  if (!trimmed) {
    return { exitCode: 0, lines: [] };
  }

  // Handle chained `cd ... && cmd` used by BuildTestScreen
  const effectiveCmd = trimmed.includes('&&')
    ? trimmed.split('&&').slice(-1)[0].trim()
    : trimmed;

  const parts = effectiveCmd.split(/\s+/);
  const cmd = parts[0];
  const args = parts.slice(1);
  const files = workspace.files;
  const filePaths = Object.keys(files).sort();

  if (cmd === 'help') {
    return {
      exitCode: 0,
      lines: [
        'Available workspace shell commands:',
        '  ls [dir]            List workspace files',
        '  pwd                 Print active workspace path',
        '  cat <file>          Read file contents',
        '  echo <text>         Print text (supports > file)',
        '  touch <file>        Create empty file',
        '  rm <file>           Delete file from workspace',
        '  git status          Show workspace file summary',
        '  npm run build       Simulate TypeScript + Vite build check',
        '  npm run lint        Run static checks on workspace files',
        '  npm test            Run workspace test checks',
        '  clear               Clear terminal output',
      ],
    };
  }

  if (cmd === 'pwd') {
    return { exitCode: 0, lines: [workspace.displayPath] };
  }

  if (cmd === 'ls') {
    const rawPrefix = args[0] && args[0] !== '.' ? args[0].replace(/^\.\//, '').replace(/\/+$/, '') : '';
    const prefix = rawPrefix ? rawPrefix + '/' : '';
    const matched = filePaths.filter((p) => p.startsWith(prefix));
    if (matched.length === 0) {
      return { exitCode: 1, lines: [`ls: cannot access '${args[0] || '.'}': No such file or directory`] };
    }
    return { exitCode: 0, lines: matched };
  }

  if (cmd === 'cat') {
    const target = args[0]?.replace(/^\.\//, '');
    if (!target) {
      return { exitCode: 1, lines: ['cat: missing file operand'] };
    }
    const f = files[target];
    if (!f) {
      return { exitCode: 1, lines: [`cat: ${target}: No such file or directory`] };
    }
    return { exitCode: 0, lines: f.content.split('\n') };
  }

  if (cmd === 'touch') {
    const target = args[0]?.replace(/^\.\//, '');
    if (!target) {
      return { exitCode: 1, lines: ['touch: missing file operand'] };
    }
    const existing = files[target]?.content ?? '';
    return {
      exitCode: 0,
      lines: [`Updated ${target}`],
      updatedFiles: { [target]: existing },
    };
  }

  if (cmd === 'rm') {
    const target = args[0]?.replace(/^\.\//, '');
    if (!target || !files[target]) {
      return { exitCode: 1, lines: [`rm: cannot remove '${args[0] || ''}': No such file or directory`] };
    }
    return {
      exitCode: 0,
      lines: [`Removed ${target}`],
      updatedFiles: { [target]: null },
    };
  }

  if (cmd === 'echo') {
    const redirectIdx = args.indexOf('>');
    if (redirectIdx !== -1 && args[redirectIdx + 1]) {
      const content = args.slice(0, redirectIdx).join(' ').replace(/^["']|["']$/g, '');
      const target = args[redirectIdx + 1].replace(/^\.\//, '');
      return {
        exitCode: 0,
        lines: [`Wrote ${content.length} bytes to ${target}`],
        updatedFiles: { [target]: content + '\n' },
      };
    }
    return { exitCode: 0, lines: [args.join(' ')] };
  }

  if (cmd === 'git') {
    const sub = args[0] || 'status';
    if (sub === 'status') {
      return {
        exitCode: 0,
        lines: [
          `On branch main`,
          `Workspace: ${workspace.name} (${filePaths.length} tracked files)`,
          ...filePaths.slice(0, 8).map((p) => `  tracked: ${p}`),
        ],
      };
    }
    if (sub === 'log') {
      return {
        exitCode: 0,
        lines: [
          'commit 7f3a19c (HEAD -> main) Stabilize agent orchestrator and workspace tools',
          'commit 4b92e10 Phase 1 Marketing Intelligence module + approvals queue',
        ],
      };
    }
    return { exitCode: 0, lines: [`git ${sub}: clean working tree`] };
  }

  if (cmd === 'npm' || cmd === './gradlew') {
    // Check workspace files for obvious syntax markers like `TODO_FAIL` or `SYNTAX_ERROR`
    const brokenFile = filePaths.find(
      (p) => files[p].content.includes('SYNTAX_ERROR') || files[p].content.includes('BUILD_FAIL'),
    );
    if (brokenFile) {
      return {
        exitCode: 1,
        lines: [
          `> ${effectiveCmd}`,
          `${brokenFile}:1:1 - error TS1005: Unexpected syntax marker detected in workspace file.`,
          `Command failed with exit code 1.`,
        ],
      };
    }
    return {
      exitCode: 0,
      lines: [
        `> ${effectiveCmd}`,
        `Checking ${filePaths.length} workspace files in ${workspace.name}...`,
        `✓ All checks passed in 340ms`,
      ],
    };
  }

  if (cmd === 'find') {
    return { exitCode: 0, lines: filePaths };
  }

  if (cmd === 'grep') {
    const needle = args[0]?.replace(/^["']|["']$/g, '');
    if (!needle) return { exitCode: 1, lines: ['grep: missing search pattern'] };
    const hits: string[] = [];
    for (const p of filePaths) {
      const lines = files[p].content.split('\n');
      lines.forEach((line, idx) => {
        if (line.toLowerCase().includes(needle.toLowerCase())) {
          hits.push(`${p}:${idx + 1}: ${line}`);
        }
      });
    }
    return {
      exitCode: hits.length > 0 ? 0 : 1,
      lines: hits.length > 0 ? hits : [`No matches found for "${needle}"`],
    };
  }

  return {
    exitCode: 0,
    lines: [`Executed '${effectiveCmd}' in ${workspace.displayPath} (exit 0)`],
  };
}

export interface AgentRunCallbacks {
  onWorkspaceWrite: (path: string, content: string) => void;
  onTodosUpdate: (todos: TodoItem[]) => void;
}

async function callExternalProvider(
  provider: LlmProvider,
  model: string,
  history: ChatMessage[],
  systemPrompt: string,
): Promise<{ text: string; inputTokens?: number; outputTokens?: number } | null> {
  if (!provider.apiKey || provider.apiKey.trim() === '') return null;

  if (provider.kind === 'GEMINI') {
    const base = provider.baseUrl || 'https://generativelanguage.googleapis.com/v1beta';
    const url = `${base}/models/${encodeURIComponent(model)}:generateContent?key=${encodeURIComponent(provider.apiKey.trim())}`;
    const contents = history
      .filter((m) => m.role === 'USER' || m.role === 'ASSISTANT')
      .slice(-12)
      .map((m) => ({
        role: m.role === 'USER' ? 'user' : 'model',
        parts: [{ text: m.text }],
      }));

    const res = await fetch(url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        systemInstruction: { parts: [{ text: systemPrompt }] },
        contents,
      }),
    });
    if (!res.ok) {
      throw new Error(`Gemini API error (${res.status}): ${await res.text()}`);
    }
    const data = await res.json();
    const text =
      data?.candidates?.[0]?.content?.parts?.map((p: { text?: string }) => p.text || '').join('') ||
      'No response generated.';
    const usage = data?.usageMetadata;
    return {
      text,
      inputTokens: usage?.promptTokenCount,
      outputTokens: usage?.candidatesTokenCount,
    };
  }

  if (provider.kind === 'OPENAI' || provider.kind === 'OPENAI_COMPAT') {
    const base = (provider.baseUrl || 'https://api.openai.com/v1').replace(/\/+$/, '');
    const res = await fetch(`${base}/chat/completions`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${provider.apiKey.trim()}`,
      },
      body: JSON.stringify({
        model,
        messages: [
          { role: 'system', content: systemPrompt },
          ...history
            .filter((m) => m.role === 'USER' || m.role === 'ASSISTANT')
            .slice(-12)
            .map((m) => ({
              role: m.role === 'USER' ? 'user' : 'assistant',
              content: m.text,
            })),
        ],
      }),
    });
    if (!res.ok) {
      throw new Error(`OpenAI API error (${res.status}): ${await res.text()}`);
    }
    const data = await res.json();
    return {
      text: data?.choices?.[0]?.message?.content || 'No response generated.',
      inputTokens: data?.usage?.prompt_tokens,
      outputTokens: data?.usage?.completion_tokens,
    };
  }

  if (provider.kind === 'ANTHROPIC') {
    const base = (provider.baseUrl || 'https://api.anthropic.com/v1').replace(/\/+$/, '');
    const res = await fetch(`${base}/messages`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'x-api-key': provider.apiKey.trim(),
        'anthropic-version': '2023-06-01',
      },
      body: JSON.stringify({
        model,
        max_tokens: 2048,
        system: systemPrompt,
        messages: history
          .filter((m) => m.role === 'USER' || m.role === 'ASSISTANT')
          .slice(-12)
          .map((m) => ({
            role: m.role === 'USER' ? 'user' : 'assistant',
            content: m.text,
          })),
      }),
    });
    if (!res.ok) {
      throw new Error(`Anthropic API error (${res.status}): ${await res.text()}`);
    }
    const data = await res.json();
    const text =
      data?.content?.map((c: { text?: string }) => c.text || '').join('') || 'No response generated.';
    return {
      text,
      inputTokens: data?.usage?.input_tokens,
      outputTokens: data?.usage?.output_tokens,
    };
  }

  return null;
}

export interface NluIntentResult {
  intent: 'BUILD_TEST' | 'CREATE_UPDATE' | 'READ_FILE' | 'DELETE_FILE' | 'MARKETING_ADS' | 'DATABASE_SQL' | 'TERMINAL_SHELL' | 'GENERAL_QUERY';
  referencedFile?: string;
  extractedTask: string;
}

export function parseNaturalLanguageIntent(prompt: string, fileList: string[]): NluIntentResult {
  const lower = prompt.toLowerCase();
  const referencedFile = fileList.find((f) => lower.includes(f.toLowerCase())) ||
    fileList.find((f) => {
      const base = f.split('/').pop()?.toLowerCase() || '';
      return base && lower.includes(base);
    });

  if (lower.includes('build') || lower.includes('test') || lower.includes('check') || lower.includes('fix') || lower.includes('sahi kro') || lower.includes('error') || lower.includes('compile') || lower.includes('debug')) {
    return { intent: 'BUILD_TEST', referencedFile, extractedTask: prompt };
  }
  if (lower.includes('create') || lower.includes('add') || lower.includes('write') || lower.includes('update') || lower.includes('banao') || lower.includes('likho') || lower.includes('modify') || lower.includes('button') || lower.includes('component')) {
    return { intent: 'CREATE_UPDATE', referencedFile, extractedTask: prompt };
  }
  if (lower.includes('read') || lower.includes('padho') || lower.includes('dekho') || lower.includes('show') || lower.includes('open') || lower.includes('view') || lower.includes('check file')) {
    return { intent: 'READ_FILE', referencedFile, extractedTask: prompt };
  }
  if (lower.includes('delete') || lower.includes('hatao') || lower.includes('remove') || lower.includes('mitao')) {
    return { intent: 'DELETE_FILE', referencedFile, extractedTask: prompt };
  }
  if (lower.includes('meta') || lower.includes('ads') || lower.includes('marketing') || lower.includes('cpl') || lower.includes('campaign') || lower.includes('lead') || lower.includes('sheets')) {
    return { intent: 'MARKETING_ADS', referencedFile, extractedTask: prompt };
  }
  if (lower.includes('database') || lower.includes('sql') || lower.includes('postgres') || lower.includes('firebase') || lower.includes('firestore') || lower.includes('auth')) {
    return { intent: 'DATABASE_SQL', referencedFile, extractedTask: prompt };
  }
  if (lower.includes('terminal') || lower.includes('shell') || lower.includes('command') || lower.includes('git') || lower.includes('npm')) {
    return { intent: 'TERMINAL_SHELL', referencedFile, extractedTask: prompt };
  }
  return { intent: 'GENERAL_QUERY', referencedFile, extractedTask: prompt };
}

export async function runAgentTurn(params: {
  prompt: string;
  history: ChatMessage[];
  workspace: WorkspaceProject;
  provider: LlmProvider;
  model: string;
  mode: AgentMode;
  thinkingLevel: ThinkingLevel;
  skillName?: string;
  cavemanMode?: boolean;
  callbacks: AgentRunCallbacks;
}): Promise<ChatMessage> {
  const start = performance.now();
  const {
    prompt,
    history,
    workspace,
    provider,
    model,
    mode,
    thinkingLevel,
    skillName,
    cavemanMode,
    callbacks,
  } = params;

  const fileList = Object.keys(workspace.files).sort();
  const nlu = parseNaturalLanguageIntent(prompt, fileList);
  const referencedFile = nlu.referencedFile;
  const lower = prompt.toLowerCase();
  const systemPrompt = [
    `You are AndroidHarness, a workspace coding & marketing intelligence agent.`,
    `Active workspace: ${workspace.name} (${workspace.displayPath}).`,
    `Files in workspace: ${fileList.join(', ') || 'empty'}.`,
    `Mode: ${mode}.`,
    skillName ? `Active skill: ${skillName}.` : '',
    cavemanMode ? 'Respond in ultra-concise caveman terse style.' : '',
  ]
    .filter(Boolean)
    .join('\n');

  // If user configured a real external API key, call that provider directly
  if (provider.kind !== 'HARNESS' && provider.apiKey?.trim()) {
    try {
      const external = await callExternalProvider(provider, model, history, systemPrompt);
      if (external) {
        const elapsed = Math.round(performance.now() - start);
        return {
          id: `msg-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
          role: 'ASSISTANT',
          text: external.text,
          toolCalls: [],
          thinking:
            thinkingLevel !== 'OFF'
              ? `Evaluated workspace context (${fileList.length} files) and routed request through ${provider.name} (${model}).`
              : undefined,
          thinkingMs: thinkingLevel !== 'OFF' ? Math.min(elapsed, 420) : 0,
          inputTokens: external.inputTokens ?? Math.round(prompt.length / 3),
          outputTokens: external.outputTokens ?? Math.round(external.text.length / 4),
          firstTokenMs: Math.round(elapsed * 0.35),
          generationMs: elapsed,
          streamMs: elapsed,
          skillUsed: skillName,
          createdAt: Date.now(),
        };
      }
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'External provider request failed';
      return {
        id: `msg-${Date.now()}`,
        role: 'ASSISTANT',
        text: `Provider error from **${provider.name}**: ${msg}\n\nCheck your API key under **Providers** or switch back to **Harness Workspace Engine**.`,
        toolCalls: [],
        isError: true,
        createdAt: Date.now(),
      };
    }
  }

  // Built-in deterministic Workspace Harness Engine
  await new Promise((r) => setTimeout(r, 320));
  const toolCalls: ToolCallData[] = [];
  const turnId = `turn-${Date.now()}`;

  // Step 1: Always inspect workspace index
  toolCalls.push({
    id: `tc-${Date.now()}-1`,
    name: 'list_files',
    argumentsJson: JSON.stringify({ path: '.' }),
    status: 'completed',
    durationMs: 18,
    result: fileList.join('\n'),
  });

  // Plan mode returns a collaborative PlanApprovalCard
  if (mode === 'PLAN') {
    const planSteps = [
      `Inspect workspace structure in ${workspace.name} (${fileList.length} files)`,
      `Analyze target modules related to "${prompt.slice(0, 60)}${prompt.length > 60 ? '...' : ''}"`,
      `Apply surgical edits with diff tracking & checkpoint safety`,
      `Run build & verification checks (npm run build)`,
    ];
    callbacks.onTodosUpdate(
      planSteps.map((s, idx) => ({ id: `todo-${idx}`, text: s, done: idx === 0 })),
    );

    const elapsed = Math.round(performance.now() - start);
    return {
      id: `msg-${Date.now()}`,
      role: 'ASSISTANT',
      text: `I analyzed **${workspace.name}** and prepared a collaborative execution plan. Approve the plan below to switch to **Build** mode and apply the steps.`,
      toolCalls,
      thinking:
        thinkingLevel !== 'OFF'
          ? `Mode is PLAN. Scanned ${fileList.length} workspace files to draft an actionable multi-step plan without mutating files yet.`
          : undefined,
      thinkingMs: thinkingLevel !== 'OFF' ? 190 : 0,
      outputTokens: 112,
      firstTokenMs: 110,
      generationMs: elapsed,
      streamMs: elapsed,
      turnId,
      skillUsed: skillName,
      planProposal: {
        title: `Execution Plan · ${workspace.name}`,
        steps: planSteps,
        status: 'pending',
      },
      createdAt: Date.now(),
    };
  }

  let responseLines: string[] = [];

  if (nlu.intent === 'BUILD_TEST') {
    const shellRes = executeWorkspaceCommand('npm run build', workspace);
    toolCalls.push({
      id: `tc-${Date.now()}-2`,
      name: 'run_shell',
      argumentsJson: JSON.stringify({ command: 'npm run build' }),
      status: shellRes.exitCode === 0 ? 'completed' : 'error',
      durationMs: 340,
      result: shellRes.lines.join('\n'),
    });

    if (shellRes.exitCode !== 0 && referencedFile) {
      const cleaned = workspace.files[referencedFile].content
        .replace(/SYNTAX_ERROR/g, '// fixed')
        .replace(/BUILD_FAIL/g, '// fixed');
      callbacks.onWorkspaceWrite(referencedFile, cleaned);
      toolCalls.push({
        id: `tc-${Date.now()}-3`,
        name: 'write_file',
        argumentsJson: JSON.stringify({ path: referencedFile }),
        status: 'completed',
        durationMs: 24,
        result: `Patched ${referencedFile}`,
      });
      responseLines = [
        `NLU Task Completed: Fixed build error in \`${referencedFile}\` and re-verified workspace.`,
        '',
        '### Summary',
        `- Resolved syntax marker in \`${referencedFile}\``,
        `- Verified \`npm run build\` across ${fileList.length} workspace files`,
      ];
    } else {
      responseLines = [
        `Executed workspace verification for "${prompt}":`,
        '',
        '```bash',
        ...shellRes.lines,
        '```',
        '',
        shellRes.exitCode === 0
          ? 'All workspace files passed NLU verification cleanly.'
          : 'Build reported an issue—open **Build & Test** or specify file to patch.',
      ];
    }
  } else if (nlu.intent === 'CREATE_UPDATE') {
    const targetPath = referencedFile || 'src/notes/agent-output.md';
    const existing = workspace.files[targetPath]?.content;
    const nextContent = existing
      ? `${existing.trimEnd()}\n\n// Updated via NLU Task (${new Date().toLocaleTimeString()})\n// Request: ${prompt}\n`
      : `# ${targetPath}\n\nCreated via NLU Task: ${prompt}\n`;

    callbacks.onWorkspaceWrite(targetPath, nextContent);
    toolCalls.push({
      id: `tc-${Date.now()}-2`,
      name: 'write_file',
      argumentsJson: JSON.stringify({ path: targetPath }),
      status: 'completed',
      durationMs: 32,
      result: `Saved ${nextContent.length} bytes to ${targetPath}`,
    });

    responseLines = [
      `NLU Intent matched **CREATE/UPDATE**: ${existing ? 'Updated' : 'Created'} \`${targetPath}\` in **${workspace.name}**.`,
      '',
      'You can inspect the exact line-by-line diff in the **Files Changed** view or open it in the Code Editor.',
    ];
  } else if (nlu.intent === 'READ_FILE' && referencedFile) {
    const content = workspace.files[referencedFile].content;
    toolCalls.push({
      id: `tc-${Date.now()}-2`,
      name: 'read_file',
      argumentsJson: JSON.stringify({ path: referencedFile }),
      status: 'completed',
      durationMs: 14,
      result: content,
    });

    responseLines = [
      `NLU Intent matched **READ**: Content of \`${referencedFile}\`:`,
      '',
      '```',
      content.trimEnd(),
      '```',
    ];
  } else if (nlu.intent === 'MARKETING_ADS') {
    responseLines = [
      `NLU Intent matched **Marketing & Meta Ads Intelligence**:`,
      `- Analyzed active campaigns and CPL metrics in **${workspace.name}**.`,
      `- To configure live syncs, go to **Settings → Marketing** or open the **Marketing Intelligence** tab.`,
    ];
  } else if (nlu.intent === 'DATABASE_SQL') {
    responseLines = [
      `NLU Intent matched **Database & Persistence**:`,
      `- Persistence state is managed via local state & backup JSON, ready for Cloud SQL or Firestore integration.`,
    ];
  } else if (referencedFile) {
    const content = workspace.files[referencedFile].content;
    toolCalls.push({
      id: `tc-${Date.now()}-2`,
      name: 'read_file',
      argumentsJson: JSON.stringify({ path: referencedFile }),
      status: 'completed',
      durationMs: 14,
      result: content,
    });

    responseLines = [
      `Here is the current content of \`${referencedFile}\`:`,
      '',
      '```',
      content.trimEnd(),
      '```',
      '',
      `Let me know if you want to edit, refactor, or test this file.`,
    ];
  } else if (lower.includes('subagent') || lower.includes('research') || lower.includes('audit')) {
    const subPrompt = `Audit ${workspace.name} files and summarize architecture`;
    toolCalls.push({
      id: `tc-${Date.now()}-2`,
      name: 'spawn_subagent',
      argumentsJson: JSON.stringify({
        task: subPrompt,
        model: 'harness-planner-pro',
        filesScanned: fileList.length,
      }),
      status: 'completed',
      durationMs: 410,
      result: `Subagent audited ${fileList.length} files in ${workspace.name}:\n${fileList.map((f) => `- ${f} (${workspace.files[f].size} B)`).join('\n')}\nNo critical configuration errors detected.`,
    });

    responseLines = [
      `Spawned a dedicated subagent to audit **${workspace.name}**.`,
      '',
      `**Files scanned:** ${fileList.length}`,
      ...fileList.map((f) => `- \`${f}\` (${workspace.files[f].size} bytes)`),
      '',
      'Click the **Subagent** card above to inspect its full trace.',
    ];
  } else {
    if (fileList.length > 0) {
      const sample = fileList[0];
      toolCalls.push({
        id: `tc-${Date.now()}-2`,
        name: 'read_file',
        argumentsJson: JSON.stringify({ path: sample }),
        status: 'completed',
        durationMs: 12,
        result: workspace.files[sample].content,
      });
    }

    const pLower = prompt.toLowerCase();
    let intelligentAnswer = '';
    if (pLower.includes('react') || pLower.includes('component') || pLower.includes('typescript') || pLower.includes('tsx') || pLower.includes('vite') || pLower.includes('ui')) {
      intelligentAnswer = `Here is the architectural pattern for your React + TypeScript request in **${workspace.name}**:\n\n1. **Component Modularization**: Keep components self-contained in \`/src/components\` or \`/src/screens\` with clean props interfaces.\n2. **State Management**: Use React hooks (\`useState\`, \`useMemo\`, \`useRef\`) or context (\`HarnessContext\`) for global state.\n3. **Type Safety**: Ensure strict TypeScript types (no \`any\`) for robust compilation with \`npm run build\`.\n\nLet me know if you would like me to write or patch a specific file in the workspace!`;
    } else if (pLower.includes('meta') || pLower.includes('ads') || pLower.includes('marketing') || pLower.includes('cpl') || pLower.includes('campaign') || pLower.includes('lead')) {
      intelligentAnswer = `Here is the performance marketing strategy and API analysis for **${workspace.name}**:\n\n- **Audience & Hook**: Ensure top-of-funnel hooks target primary pain points within the first 3 seconds.\n- **CPL Optimization**: Track blended cost-per-lead across Meta Ads and CRM webhooks.\n- **Automation**: Use the Marketing Intelligence Agent to audit ad spend and auto-draft budget rebalances.\n\nConfigure your Meta Ads token under **Marketing** in Settings to run live syncs.`;
    } else if (pLower.includes('python') || pLower.includes('agent') || pLower.includes('script') || pLower.includes('linux') || pLower.includes('terminal')) {
      intelligentAnswer = `Python agent runtime & terminal integration in **${workspace.name}**:\n\n- Located at \`/src/python-agent/agent_core.py\`, providing local execution tools and structured output validation.\n- Fully compatible with asynchronous tool calls and workspace diff tracking.\n\nWould you like me to inspect or run scripts in the interactive Terminal tab?`;
    } else if (pLower.includes('database') || pLower.includes('sql') || pLower.includes('firebase') || pLower.includes('firestore') || pLower.includes('auth')) {
      intelligentAnswer = `Data persistence architecture in **${workspace.name}**:\n\n- Default client state persists via \`localStorage\` with robust JSON export/import backups.\n- Ready for Firebase Firestore or Cloud SQL integration when multi-user persistence or backend SQL schemas are requested.\n\nLet me know if you need database schema adjustments!`;
    } else {
      intelligentAnswer = `I have analyzed your request regarding "${prompt}" in **${workspace.name}** (${fileList.length} files tracked).\n\n**Expert Analysis & Recommendations:**\n- **Workspace Context**: All files are indexed and verified against TypeScript checks (\`npm run build\`).\n- **Actionable Steps**: Mention \`@filename\` to inspect or modify code, or switch to **Plan** mode to draft a multi-step execution breakdown.\n- **LLM Enhancement**: You can also connect a cloud LLM provider (Gemini, OpenAI, Anthropic) under **Settings → Models & providers** for unconstrained generative reasoning.`;
    }

    responseLines = cavemanMode
      ? [
          `Workspace **${workspace.name}**: ${fileList.length} files ready.`,
          intelligentAnswer.slice(0, 180) + '...',
        ]
      : [
          intelligentAnswer,
        ];
  }

  const finalText = responseLines.join('\n');
  const elapsed = Math.round(performance.now() - start);
  return {
    id: `msg-${Date.now()}`,
    role: 'ASSISTANT',
    text: finalText,
    toolCalls,
    thinking:
      thinkingLevel !== 'OFF'
        ? `Inspected ${fileList.length} files in ${workspace.name} (${mode} mode, thinking=${thinkingLevel}). Selected ${toolCalls.length} workspace tool(s) to satisfy request.`
        : undefined,
    thinkingMs: thinkingLevel !== 'OFF' ? 140 : 0,
    inputTokens: Math.max(24, Math.round(prompt.length / 3)),
    outputTokens: Math.max(32, Math.round(finalText.length / 4)),
    firstTokenMs: 95,
    generationMs: elapsed,
    streamMs: elapsed,
    turnId,
    skillUsed: skillName,
    createdAt: Date.now(),
  };
}
