export type Role = 'SYSTEM' | 'USER' | 'ASSISTANT' | 'TOOL';

export type AgentMode = 'BUILD' | 'PLAN';

export type ThinkingLevel = 'OFF' | 'LOW' | 'MEDIUM' | 'HIGH';

export type ThemeMode = 'SYSTEM' | 'LIGHT' | 'DARK' | 'AMOLED';

export type PermissionMode = 'ASK' | 'AUTO_WORKSPACE' | 'FULL_ACCESS';

export type RouteId =
  | 'setup'
  | 'chat'
  | 'files'
  | 'changes'
  | 'viewer'
  | 'terminal'
  | 'terminal-device'
  | 'build-test'
  | 'automation'
  | 'marketing'
  | 'connectors'
  | 'providers'
  | 'skills'
  | 'stats'
  | 'settings'
  | 'subagent';

export interface ToolCallData {
  id: string;
  name: string;
  argumentsJson: string;
  status?: 'running' | 'completed' | 'error';
  result?: string;
  durationMs?: number;
}

export interface ImageRef {
  name: string;
  mime: string;
  dataUrl?: string;
}

export interface ChatMessage {
  id: string;
  role: Role;
  text: string;
  toolCalls: ToolCallData[];
  toolCallId?: string;
  toolName?: string;
  isError?: boolean;
  thinking?: string;
  thinkingMs?: number;
  outputTokens?: number;
  inputTokens?: number;
  cachedTokens?: number;
  generationMs?: number;
  firstTokenMs?: number;
  streamMs?: number;
  images?: ImageRef[];
  turnId?: string;
  skillUsed?: string;
  planProposal?: {
    title: string;
    steps: string[];
    status: 'pending' | 'approved' | 'rejected';
  };
  approvalRequest?: {
    id: string;
    action: string;
    detail: string;
    status: 'pending' | 'approved' | 'denied';
  };
  questionRequest?: {
    id: string;
    question: string;
    options: string[];
    answer?: string;
  };
  createdAt: number;
}

export interface ChatSession {
  id: string;
  title: string;
  workspaceId: string;
  createdAt: number;
  updatedAt: number;
  messages: ChatMessage[];
  mode: AgentMode;
  compactedCount?: number;
}

export interface SessionFileChange {
  path: string;
  added: number;
  removed: number;
  beforeContent: string;
  afterContent: string;
  isDeleted?: boolean;
  updatedAt: number;
}

export interface TodoItem {
  id: string;
  text: string;
  done: boolean;
}

export interface WorkspaceFile {
  path: string;
  content: string;
  isDirectory?: boolean;
  updatedAt: number;
  size: number;
}

export interface WorkspaceProject {
  id: string;
  name: string;
  kind: 'LOCAL' | 'SSH';
  kindLabel: string;
  displayPath: string;
  sshHost?: string;
  sshUser?: string;
  files: Record<string, WorkspaceFile>;
  createdAt: number;
}

export type ProviderKind = 'HARNESS' | 'GEMINI' | 'OPENAI' | 'ANTHROPIC' | 'OPENAI_COMPAT';

export interface LlmProvider {
  id: string;
  name: string;
  kind: ProviderKind;
  model: string;
  availableModels: string[];
  baseUrl?: string;
  apiKey?: string;
  isConnected: boolean;
}

export interface SkillItem {
  id: string;
  name: string;
  description: string;
  source: 'BUNDLED' | 'USER' | 'PROJECT';
  content: string;
  enabled: boolean;
}

export type AutomationSchedule = 'MANUAL' | 'ONCE' | 'DAILY' | 'INTERVAL';
export type AutomationStatus = 'IDLE' | 'RUNNING' | 'SUCCEEDED' | 'FAILED';

export interface AutomationTask {
  id: string;
  title: string;
  prompt: string;
  checkCommand?: string;
  projectId: string;
  projectName: string;
  schedule: AutomationSchedule;
  scheduledAt?: string;
  hour: number;
  minute: number;
  intervalMinutes?: number;
  providerId?: string;
  model?: string;
  enabled: boolean;
  status: AutomationStatus;
  lastRunAt?: number;
  lastSessionId?: string;
}

export interface AutomationHistoryEntry {
  id: string;
  taskId: string;
  taskTitle: string;
  status: 'SUCCEEDED' | 'FAILED';
  summary: string;
  startedAt: number;
  durationMs: number;
  sessionId?: string;
}

export interface BuildCommand {
  id: string;
  workspaceId: string;
  name: string;
  command: string;
}

export interface ConnectorItem {
  id: string;
  name: string;
  provider: string;
  description: string;
  isConnected: boolean;
  capabilities: string[];
  accountHint?: string;
}

export interface MarketingCampaign {
  id: string;
  name: string;
  channel: string;
  status: 'ACTIVE' | 'PAUSED' | 'DRAFT';
  spend: number;
  impressions: number;
  clicks: number;
  leads: number;
  revenue: number;
  isDemo: boolean;
}

export interface MarketingLead {
  id: string;
  name: string;
  phone: string;
  email: string;
  source: string;
  campaignId?: string;
  status: 'new' | 'contacted' | 'qualified' | 'enrolled' | 'lost';
  notes: string;
  createdAt: number;
  isDemo: boolean;
}

export interface MarketingRecommendation {
  id: string;
  title: string;
  rationale: string;
  impact: 'HIGH' | 'MEDIUM' | 'LOW';
  category: string;
  isDemo: boolean;
}

export interface MarketingApproval {
  id: string;
  actionType: string;
  target: string;
  summary: string;
  payloadPreview: string;
  status: 'PENDING' | 'APPROVED' | 'REJECTED';
  createdAt: number;
  isDemo: boolean;
}

export interface MarketingReport {
  id: string;
  title: string;
  period: string;
  summary: string;
  createdAt: number;
  isDemo: boolean;
}

export interface MarketingSeoItem {
  id: string;
  keyword: string;
  url: string;
  position: number;
  searchVolume: number;
  status: 'INDEXED' | 'NEEDS_WORK' | 'TRACKING';
  isDemo: boolean;
}

export interface MarketingCreativeItem {
  id: string;
  headline: string;
  format: string;
  channel: string;
  angle: string;
  status: 'DRAFT' | 'READY' | 'ACTIVE';
  isDemo: boolean;
}

export interface MarketingAgentRun {
  id: string;
  agentName: string;
  objective: string;
  output: string;
  ranAt: number;
  isDemo: boolean;
}

export interface MarketingStateData {
  includeDemo: boolean;
  campaigns: MarketingCampaign[];
  leads: MarketingLead[];
  recommendations: MarketingRecommendation[];
  approvals: MarketingApproval[];
  reports: MarketingReport[];
  seoItems: MarketingSeoItem[];
  creatives: MarketingCreativeItem[];
  agentRuns: MarketingAgentRun[];
  credentials: {
    metaAdsToken?: string;
    metaAppId?: string;
    metaAdAccountId?: string;
    adAccountId?: string;
    useDefaultAdAccount?: boolean;
    googleAccessToken?: string;
    sheetsSpreadsheetId?: string;
    crmApiKey?: string;
    crmWebhookUrl?: string;
  };
}

export interface AppSettings {
  onboardingDone: boolean;
  themeMode: ThemeMode;
  activeProviderId: string;
  activeModel: string;
  thinkingLevel: ThinkingLevel;
  permissionMode: PermissionMode;
  contextLimitTokens: number;
  resumeLastChat: boolean;
  lastActiveSessionId: string | null;
  pinnedSessions: string[];
  archivedSessions: string[];
  disabledSkills: string[];
  cavemanMode: boolean;
  webSearchProvider: 'keyless' | 'exa' | 'tavily';
  searchApiKey?: string;
  githubToken?: string;
  rememberedGrants: string[];
}
