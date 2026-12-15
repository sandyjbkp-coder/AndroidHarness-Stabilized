import { MarketingCampaign, MarketingStateData } from '../types/harness';

const META_GRAPH_VERSION = 'v21.0';
const META_GRAPH_BASE = `https://graph.facebook.com/${META_GRAPH_VERSION}`;

export interface MetaAdAccount {
  id: string;
  accountId: string;
  name: string;
  currency: string;
  accountStatus: number;
  statusLabel: string;
}

export interface MetaSyncResult {
  adAccountId: string;
  campaigns: Omit<MarketingCampaign, 'id' | 'isDemo'>[];
  syncedAt: number;
  totalSpend: number;
  totalLeads: number;
}

export function normalizeAdAccountId(raw?: string | null): string {
  const trimmed = (raw || '').trim();
  if (!trimmed) return '';
  if (trimmed.toLowerCase().startsWith('act_')) {
    return `act_${trimmed.slice(4).trim()}`;
  }
  if (/^\d+$/.test(trimmed)) {
    return `act_${trimmed}`;
  }
  return trimmed;
}

export function validateMetaCredentials(params: {
  accessToken?: string;
  adAccountId?: string;
  requireAccount?: boolean;
}): { ok: true; token: string; adAccountId: string } | { ok: false; error: string } {
  const token = (params.accessToken || '').trim();
  if (!token) {
    return {
      ok: false,
      error: 'Enter a Meta Graph API access token before running Meta operations.',
    };
  }

  const normalizedAccount = normalizeAdAccountId(params.adAccountId);
  if (params.requireAccount && !normalizedAccount) {
    return {
      ok: false,
      error:
        'Explicit Ad Account ID is required (e.g. act_1234567890). Select one from accessible accounts or enter it above.',
    };
  }

  if (normalizedAccount && !/^act_\d+$/.test(normalizedAccount)) {
    return {
      ok: false,
      error: `Invalid Meta Ad Account ID "${normalizedAccount}". Expected format: act_<numeric_id>.`,
    };
  }

  return { ok: true, token, adAccountId: normalizedAccount };
}

export function mapAccountStatus(code: number | undefined): string {
  switch (code) {
    case 1:
      return 'ACTIVE';
    case 2:
      return 'DISABLED';
    case 3:
      return 'UNSETTLED';
    case 7:
      return 'PENDING_RISK_REVIEW';
    case 8:
      return 'PENDING_SETTLEMENT';
    case 9:
      return 'IN_GRACE_PERIOD';
    case 100:
      return 'PENDING_CLOSURE';
    case 101:
      return 'CLOSED';
    default:
      return 'UNKNOWN';
  }
}

interface RawMetaAccount {
  id?: string;
  account_id?: string;
  name?: string;
  currency?: string;
  account_status?: number;
}

export function parseMetaAdAccountsResponse(payload: unknown): MetaAdAccount[] {
  const data = (payload as { data?: RawMetaAccount[] })?.data;
  if (!Array.isArray(data)) return [];
  return data
    .filter((item) => Boolean(item && (item.id || item.account_id)))
    .map((item) => {
      const normalizedId = normalizeAdAccountId(item.id || item.account_id || '');
      const numericId = (item.account_id || normalizedId.replace(/^act_/, '')).trim();
      return {
        id: normalizedId,
        accountId: numericId,
        name: (item.name || '').trim() || normalizedId,
        currency: (item.currency || 'USD').trim(),
        accountStatus: typeof item.account_status === 'number' ? item.account_status : 0,
        statusLabel: mapAccountStatus(item.account_status),
      };
    });
}

interface RawMetaAction {
  action_type?: string;
  value?: string | number;
}

interface RawMetaInsightRow {
  spend?: string | number;
  impressions?: string | number;
  clicks?: string | number;
  actions?: RawMetaAction[];
  action_values?: RawMetaAction[];
}

interface RawMetaCampaign {
  id?: string;
  name?: string;
  effective_status?: string;
  status?: string;
  insights?: {
    data?: RawMetaInsightRow[];
  };
}

function mapCampaignStatus(raw?: string): MarketingCampaign['status'] {
  const upper = (raw || '').toUpperCase();
  if (upper === 'ACTIVE') return 'ACTIVE';
  if (upper === 'PAUSED' || upper === 'CAMPAIGN_PAUSED' || upper === 'ADSET_PAUSED') {
    return 'PAUSED';
  }
  return 'DRAFT';
}

function extractLeadCount(actions?: RawMetaAction[]): number {
  if (!Array.isArray(actions)) return 0;
  const leadTypes = new Set([
    'lead',
    'onsite_conversion.lead_grouped',
    'offsite_conversion.fb_pixel_lead',
    'omni_complete_registration',
  ]);
  let maxLeads = 0;
  for (const act of actions) {
    if (act.action_type && leadTypes.has(act.action_type)) {
      const n = Number(act.value) || 0;
      if (n > maxLeads) maxLeads = n;
    }
  }
  return Math.round(maxLeads);
}

function extractRevenue(actionValues?: RawMetaAction[]): number {
  if (!Array.isArray(actionValues)) return 0;
  const revTypes = new Set(['purchase', 'omni_purchase', 'offsite_conversion.fb_pixel_purchase']);
  let total = 0;
  for (const act of actionValues) {
    if (act.action_type && revTypes.has(act.action_type)) {
      total += Number(act.value) || 0;
    }
  }
  return total;
}

export function parseMetaCampaignsResponse(
  payload: unknown,
): Omit<MarketingCampaign, 'id' | 'isDemo'>[] {
  const data = (payload as { data?: RawMetaCampaign[] })?.data;
  if (!Array.isArray(data)) return [];
  return data.map((camp) => {
    const insight = camp.insights?.data?.[0];
    return {
      name: (camp.name || camp.id || 'Untitled Meta Campaign').trim(),
      channel: 'Meta Ads',
      status: mapCampaignStatus(camp.effective_status || camp.status),
      spend: Number(insight?.spend) || 0,
      impressions: Math.round(Number(insight?.impressions) || 0),
      clicks: Math.round(Number(insight?.clicks) || 0),
      leads: extractLeadCount(insight?.actions),
      revenue: extractRevenue(insight?.action_values),
    };
  });
}

function extractMetaErrorMessage(payload: unknown, fallbackStatus: number): string {
  const err = (payload as { error?: { message?: string; code?: number; error_subcode?: number } })
    ?.error;
  if (err?.message) {
    const codePart = err.code ? ` (code ${err.code})` : '';
    return `Meta Graph API error${codePart}: ${err.message}`;
  }
  return `Meta Graph API request failed with HTTP ${fallbackStatus}.`;
}

export async function fetchAccessibleAdAccounts(
  accessToken: string,
  fetchImpl: typeof fetch = fetch,
): Promise<MetaAdAccount[]> {
  const validation = validateMetaCredentials({ accessToken, requireAccount: false });
  if (!validation.ok) {
    throw new Error(validation.error);
  }

  const fields = 'id,account_id,name,account_status,currency';
  const url = `${META_GRAPH_BASE}/me/adaccounts?fields=${encodeURIComponent(fields)}&limit=50&access_token=${encodeURIComponent(validation.token)}`;

  const res = await fetchImpl(url, { method: 'GET' });
  const json = await res.json().catch(() => null);
  if (!res.ok) {
    throw new Error(extractMetaErrorMessage(json, res.status));
  }
  return parseMetaAdAccountsResponse(json);
}

export async function syncMetaAdAccount(
  accessToken: string,
  adAccountId: string,
  fetchImpl: typeof fetch = fetch,
): Promise<MetaSyncResult> {
  const validation = validateMetaCredentials({
    accessToken,
    adAccountId,
    requireAccount: true,
  });
  if (!validation.ok) {
    throw new Error(validation.error);
  }

  const fields =
    'id,name,status,effective_status,insights.date_preset(last_30d){spend,impressions,clicks,actions,action_values}';
  const url = `${META_GRAPH_BASE}/${encodeURIComponent(validation.adAccountId)}/campaigns?fields=${encodeURIComponent(fields)}&limit=50&access_token=${encodeURIComponent(validation.token)}`;

  const res = await fetchImpl(url, { method: 'GET' });
  const json = await res.json().catch(() => null);
  if (!res.ok) {
    throw new Error(extractMetaErrorMessage(json, res.status));
  }

  const campaigns = parseMetaCampaignsResponse(json);
  const totalSpend = campaigns.reduce((sum, c) => sum + c.spend, 0);
  const totalLeads = campaigns.reduce((sum, c) => sum + c.leads, 0);

  return {
    adAccountId: validation.adAccountId,
    campaigns,
    syncedAt: Date.now(),
    totalSpend,
    totalLeads,
  };
}

export function parseCredentialsCacheText(
  rawText: string,
): { ok: true; patch: Partial<MarketingStateData['credentials']>; importedCount: number } | { ok: false; error: string } {
  const trimmed = rawText.trim();
  if (!trimmed) {
    return { ok: false, error: 'Selected cache file is empty.' };
  }

  let kv: Record<string, string> = {};
  if (trimmed.startsWith('{')) {
    try {
      const parsed = JSON.parse(trimmed) as Record<string, unknown>;
      const source =
        parsed.credentials && typeof parsed.credentials === 'object'
          ? (parsed.credentials as Record<string, unknown>)
          : parsed;
      for (const [k, v] of Object.entries(source)) {
        if (typeof v === 'string' && v.trim()) {
          kv[k.toLowerCase()] = v.trim();
        }
      }
    } catch {
      return { ok: false, error: 'Cache file is not valid JSON.' };
    }
  } else {
    // Support KEY=VALUE .env style cache files
    for (const line of trimmed.split(/\r?\n/)) {
      const clean = line.trim();
      if (!clean || clean.startsWith('#')) continue;
      const eqIdx = clean.indexOf('=');
      if (eqIdx === -1) continue;
      const key = clean.slice(0, eqIdx).trim().toLowerCase();
      const val = clean.slice(eqIdx + 1).trim().replace(/^["']|["']$/g, '');
      if (key && val) kv[key] = val;
    }
  }

  const pick = (...keys: string[]) => {
    for (const k of keys) {
      if (kv[k]) return kv[k];
    }
    return undefined;
  };

  const patch: Partial<MarketingStateData['credentials']> = {};
  const metaAdsToken = pick('metaadstoken', 'meta_access_token', 'meta_ads_token', 'access_token', 'fb_access_token');
  const metaAppId = pick('metaappid', 'meta_app_id', 'fb_app_id', 'app_id');
  const rawAccountId = pick('adaccountid', 'metaadaccountid', 'meta_ad_account_id', 'ad_account_id');
  const googleAccessToken = pick('googleaccesstoken', 'google_access_token', 'sheets_access_token');
  const sheetsSpreadsheetId = pick('sheetsspreadsheetid', 'sheets_spreadsheet_id', 'spreadsheet_id');
  const crmApiKey = pick('crmapikey', 'crm_api_key');
  const crmWebhookUrl = pick('crmwebhookurl', 'crm_webhook_url', 'crm_base_url');

  if (metaAdsToken) patch.metaAdsToken = metaAdsToken;
  if (metaAppId) patch.metaAppId = metaAppId;
  if (rawAccountId) {
    const normalized = normalizeAdAccountId(rawAccountId);
    patch.adAccountId = normalized;
    patch.metaAdAccountId = normalized;
  }
  if (googleAccessToken) patch.googleAccessToken = googleAccessToken;
  if (sheetsSpreadsheetId) patch.sheetsSpreadsheetId = sheetsSpreadsheetId;
  if (crmApiKey) patch.crmApiKey = crmApiKey;
  if (crmWebhookUrl) patch.crmWebhookUrl = crmWebhookUrl;

  const importedCount = Object.keys(patch).length;
  if (importedCount === 0) {
    return {
      ok: false,
      error:
        'No recognized credential keys found (expected JSON or KEY=VALUE with meta_access_token, meta_app_id, ad_account_id, sheets_spreadsheet_id, etc.).',
    };
  }

  return { ok: true, patch, importedCount };
}
