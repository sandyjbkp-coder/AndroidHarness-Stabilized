import React, { useMemo, useRef, useState } from 'react';
import {
  AlertCircle,
  ArrowLeft,
  Bot,
  Brush,
  Check,
  CheckCircle2,
  ClipboardCheck,
  FileText,
  LayoutDashboard,
  Loader2,
  Megaphone,
  Plug,
  Plus,
  RefreshCw,
  Search,
  Settings,
  Users,
  X,
} from 'lucide-react';
import { useHarness } from '../store/HarnessContext';
import { MarketingLead } from '../types/harness';
import { formatRelativeTime } from '../utils/diff';
import {
  fetchAccessibleAdAccounts,
  MetaAdAccount,
  normalizeAdAccountId,
  parseCredentialsCacheText,
  syncMetaAdAccount,
} from '../services/metaAdsService';

type MarketingTab =
  | 'Overview'
  | 'Campaigns'
  | 'Leads'
  | 'SEO'
  | 'Creative'
  | 'Reports'
  | 'Agents'
  | 'Approvals'
  | 'Integrations'
  | 'Settings';

const TABS: { id: MarketingTab; icon: React.FC<{ className?: string }> }[] = [
  { id: 'Overview', icon: LayoutDashboard },
  { id: 'Campaigns', icon: Megaphone },
  { id: 'Leads', icon: Users },
  { id: 'SEO', icon: Search },
  { id: 'Creative', icon: Brush },
  { id: 'Reports', icon: FileText },
  { id: 'Agents', icon: Bot },
  { id: 'Approvals', icon: ClipboardCheck },
  { id: 'Integrations', icon: Plug },
  { id: 'Settings', icon: Settings },
];

export const MarketingDashboardScreen: React.FC = () => {
  const {
    marketing,
    toggleMarketingDemo,
    loadDemoMarketingData,
    clearDemoMarketingData,
    addMarketingCampaign,
    addMarketingLead,
    updateLeadStatus,
    queueMarketingApproval,
    decideMarketingApproval,
    runMarketingAgent,
    updateMarketingCredentials,
    syncMetaCampaigns,
    goBack,
  } = useHarness();

  const [activeTab, setActiveTab] = useState<MarketingTab>('Overview');
  const [newCampName, setNewCampName] = useState('');
  const [newCampChannel, setNewCampChannel] = useState('Meta Ads');
  const [newCampSpend, setNewCampSpend] = useState('');
  const [newLeadName, setNewLeadName] = useState('');
  const [newLeadPhone, setNewLeadPhone] = useState('');
  const [newLeadEmail, setNewLeadEmail] = useState('');
  const [agentObjective, setAgentObjective] = useState('');

  // Meta Ads Integrations interactive state
  const [accessibleAccounts, setAccessibleAccounts] = useState<MetaAdAccount[]>([]);
  const [accountsLoading, setAccountsLoading] = useState(false);
  const [accountsMessage, setAccountsMessage] = useState<{
    tone: 'success' | 'error' | 'info';
    text: string;
  } | null>(null);
  const [syncLoading, setSyncLoading] = useState(false);
  const [integrationStatus, setIntegrationStatus] = useState<{
    tone: 'success' | 'error' | 'info';
    text: string;
    showCampaignsLink?: boolean;
  } | null>(null);
  const cacheFileInputRef = useRef<HTMLInputElement | null>(null);

  const effectiveAdAccountId =
    marketing.credentials.adAccountId ?? marketing.credentials.metaAdAccountId ?? '';
  const useDefaultAdAccount = marketing.credentials.useDefaultAdAccount ?? true;

  const handleAdAccountChange = (value: string) => {
    updateMarketingCredentials({
      adAccountId: value,
      metaAdAccountId: value,
    });
    if (integrationStatus?.tone === 'error') {
      setIntegrationStatus(null);
    }
  };

  const handleListAccessibleAccounts = async () => {
    setAccountsLoading(true);
    setAccountsMessage(null);
    try {
      const accounts = await fetchAccessibleAdAccounts(marketing.credentials.metaAdsToken || '');
      setAccessibleAccounts(accounts);
      if (accounts.length === 0) {
        setAccountsMessage({
          tone: 'info',
          text: 'No accessible ad accounts were returned for this token. Verify ads_read permission in Meta Business Manager.',
        });
      } else {
        setAccountsMessage({
          tone: 'success',
          text: `Loaded ${accounts.length} accessible ad account(s). Select one below to bind it.`,
        });
        if (!effectiveAdAccountId.trim() && useDefaultAdAccount) {
          handleAdAccountChange(accounts[0].id);
        }
      }
    } catch (err) {
      setAccessibleAccounts([]);
      setAccountsMessage({
        tone: 'error',
        text: err instanceof Error ? err.message : 'Failed to list accessible Meta ad accounts.',
      });
    } finally {
      setAccountsLoading(false);
    }
  };

  const handleSaveCredentials = () => {
    const normalized = normalizeAdAccountId(effectiveAdAccountId);
    if (normalized && normalized !== effectiveAdAccountId) {
      updateMarketingCredentials({
        adAccountId: normalized,
        metaAdAccountId: normalized,
      });
    }
    setIntegrationStatus({
      tone: 'success',
      text: normalized
        ? `Credentials saved for account ${normalized}.`
        : 'Credentials saved to workspace storage.',
    });
  };

  const handleSyncMetaNow = async () => {
    setSyncLoading(true);
    setIntegrationStatus(null);
    try {
      const normalized = normalizeAdAccountId(effectiveAdAccountId);
      if (normalized && normalized !== effectiveAdAccountId) {
        updateMarketingCredentials({
          adAccountId: normalized,
          metaAdAccountId: normalized,
        });
      }
      const result = await syncMetaAdAccount(
        marketing.credentials.metaAdsToken || '',
        normalized,
      );
      syncMetaCampaigns(result.adAccountId, result.campaigns);
      setIntegrationStatus({
        tone: 'success',
        text: `Synced ${result.campaigns.length} campaign(s) from ${result.adAccountId} · Spend ${result.totalSpend.toFixed(2)} · ${result.totalLeads} lead(s).`,
        showCampaignsLink: result.campaigns.length > 0,
      });
    } catch (err) {
      setIntegrationStatus({
        tone: 'error',
        text: err instanceof Error ? err.message : 'Meta Ads sync failed.',
      });
    } finally {
      setSyncLoading(false);
    }
  };

  const handleImportCacheFile = (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      const res = parseCredentialsCacheText(String(reader.result || ''));
      if (!res.ok) {
        setIntegrationStatus({ tone: 'error', text: res.error });
      } else {
        updateMarketingCredentials(res.patch);
        setIntegrationStatus({
          tone: 'success',
          text: `Imported ${res.importedCount} credential field(s) from ${file.name}.`,
        });
      }
    };
    reader.onerror = () => {
      setIntegrationStatus({ tone: 'error', text: `Could not read ${file.name}.` });
    };
    reader.readAsText(file);
    e.target.value = '';
  };

  const visibleCampaigns = useMemo(
    () => marketing.campaigns.filter((c) => marketing.includeDemo || !c.isDemo),
    [marketing.campaigns, marketing.includeDemo],
  );
  const visibleLeads = useMemo(
    () => marketing.leads.filter((l) => marketing.includeDemo || !l.isDemo),
    [marketing.leads, marketing.includeDemo],
  );
  const visibleRecs = useMemo(
    () => marketing.recommendations.filter((r) => marketing.includeDemo || !r.isDemo),
    [marketing.recommendations, marketing.includeDemo],
  );
  const visibleApprovals = useMemo(
    () => marketing.approvals.filter((a) => marketing.includeDemo || !a.isDemo),
    [marketing.approvals, marketing.includeDemo],
  );
  const visibleReports = useMemo(
    () => marketing.reports.filter((r) => marketing.includeDemo || !r.isDemo),
    [marketing.reports, marketing.includeDemo],
  );
  const visibleSeo = useMemo(
    () => marketing.seoItems.filter((s) => marketing.includeDemo || !s.isDemo),
    [marketing.seoItems, marketing.includeDemo],
  );
  const visibleCreatives = useMemo(
    () => marketing.creatives.filter((c) => marketing.includeDemo || !c.isDemo),
    [marketing.creatives, marketing.includeDemo],
  );

  const totalSpend = visibleCampaigns.reduce((s, c) => s + c.spend, 0);
  const leadCount = visibleLeads.length;
  const campaignLeads = visibleCampaigns.reduce((s, c) => s + c.leads, 0);
  const effectiveLeads = Math.max(leadCount, campaignLeads);
  const blendedCpl = effectiveLeads > 0 && totalSpend > 0 ? totalSpend / effectiveLeads : null;
  const pendingApprovals = visibleApprovals.filter((a) => a.status === 'PENDING');

  const metaConnected = Boolean(marketing.credentials.metaAdsToken?.trim());
  const sheetsConnected = Boolean(marketing.credentials.sheetsSpreadsheetId?.trim());
  const crmConnected = Boolean(marketing.credentials.crmWebhookUrl?.trim());

  return (
    <div className="flex flex-col h-full min-h-0">
      <header
        className="flex items-center justify-between gap-3 px-4 py-3 border-b shrink-0"
        style={{ borderColor: 'var(--border-hairline)' }}
      >
        <div className="flex items-center gap-3 min-w-0">
          <button type="button" onClick={goBack} className="p-2 rounded-xl hover:bg-white/5">
            <ArrowLeft className="w-5 h-5" />
          </button>
          <div className="min-w-0">
            <h1 className="text-sm font-semibold truncate">Marketing Intelligence</h1>
            <div className="text-xs truncate" style={{ color: 'var(--text-secondary)' }}>
              Live Mode · Real Workspace & API Data
            </div>
          </div>
        </div>
      </header>

      {/* Scrollable 10-tab navigation strip */}
      <div
        className="flex items-center gap-1 px-3 py-2 border-b overflow-x-auto shrink-0"
        style={{
          backgroundColor: 'var(--bg-surface-low)',
          borderColor: 'var(--border-hairline)',
        }}
      >
        {TABS.map((tab) => {
          const Icon = tab.icon;
          const active = activeTab === tab.id;
          return (
            <button
              key={tab.id}
              type="button"
              onClick={() => setActiveTab(tab.id)}
              className="flex items-center gap-1.5 px-3 py-1.5 rounded-xl text-xs font-medium whitespace-nowrap shrink-0 transition-colors"
              style={
                active
                  ? {
                      backgroundColor: 'var(--accent-primary)',
                      color: 'var(--accent-on-primary)',
                    }
                  : { color: 'var(--text-secondary)' }
              }
            >
              <Icon className="w-3.5 h-3.5" />
              <span>{tab.id}</span>
            </button>
          );
        })}
      </div>

      <div className="flex-1 overflow-y-auto p-4 space-y-4">
        {activeTab === 'Overview' && (
          <div className="space-y-4">
            {/* KPI Grid */}
            <div className="grid grid-cols-2 md:grid-cols-3 lg:grid-cols-6 gap-3">
              {[
                { label: 'Spend', value: totalSpend === 0 ? '—' : totalSpend.toFixed(2) },
                { label: 'Leads', value: String(leadCount) },
                { label: 'Blended CPL', value: blendedCpl ? blendedCpl.toFixed(2) : '—' },
                { label: 'Campaigns', value: String(visibleCampaigns.length) },
                { label: 'Pending Approvals', value: String(pendingApprovals.length) },
                { label: 'Recommendations', value: String(visibleRecs.length) },
              ].map((kpi) => (
                <div
                  key={kpi.label}
                  className="rounded-2xl border p-3.5"
                  style={{
                    backgroundColor: 'var(--bg-surface-container)',
                    borderColor: 'var(--border-hairline)',
                  }}
                >
                  <div className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>
                    {kpi.label}
                  </div>
                  <div className="text-lg font-semibold font-mono tabular-nums mt-1">
                    {kpi.value}
                  </div>
                </div>
              ))}
            </div>

            {visibleCampaigns.length === 0 && visibleLeads.length === 0 ? (
              <div
                className="rounded-2xl border p-8 text-center space-y-3"
                style={{
                  backgroundColor: 'var(--bg-surface-container)',
                  borderColor: 'var(--border-hairline)',
                }}
              >
                <div className="text-sm font-semibold">No marketing data yet</div>
                <p className="text-xs max-w-md mx-auto" style={{ color: 'var(--text-secondary)' }}>
                  Connect Meta Ads, Google Sheets, or CRM credentials, or load explicit DEMO
                  samples to explore the intelligence dashboard offline.
                </p>
                <div className="flex justify-center gap-2 pt-2">
                  <button
                    type="button"
                    onClick={loadDemoMarketingData}
                    className="px-4 py-2 rounded-xl text-xs font-medium"
                    style={{
                      backgroundColor: 'var(--accent-primary)',
                      color: 'var(--accent-on-primary)',
                    }}
                  >
                    Load DEMO samples
                  </button>
                  <button
                    type="button"
                    onClick={() => setActiveTab('Integrations')}
                    className="px-4 py-2 rounded-xl border text-xs font-medium"
                    style={{ borderColor: 'var(--border-hairline)' }}
                  >
                    Integrations
                  </button>
                </div>
              </div>
            ) : (
              <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
                <div
                  className="rounded-2xl border p-4 space-y-2.5"
                  style={{
                    backgroundColor: 'var(--bg-surface-container)',
                    borderColor: 'var(--border-hairline)',
                  }}
                >
                  <div className="text-xs font-semibold">Top Recommendations</div>
                  {visibleRecs.map((rec) => (
                    <div
                      key={rec.id}
                      className="p-3 rounded-xl border space-y-1"
                      style={{
                        backgroundColor: 'var(--bg-surface-low)',
                        borderColor: 'var(--border-hairline)',
                      }}
                    >
                      <div className="text-xs font-semibold">
                        {rec.title} · {rec.impact}
                      </div>
                      <div className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>
                        {rec.rationale}
                      </div>
                    </div>
                  ))}
                </div>
                <div
                  className="rounded-2xl border p-4 space-y-2.5"
                  style={{
                    backgroundColor: 'var(--bg-surface-container)',
                    borderColor: 'var(--border-hairline)',
                  }}
                >
                  <div className="text-xs font-semibold">Approval Queue</div>
                  {pendingApprovals.length === 0 ? (
                    <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
                      No pending external write requests.
                    </div>
                  ) : (
                    pendingApprovals.map((app) => (
                      <div
                        key={app.id}
                        className="p-3 rounded-xl border flex items-center justify-between gap-3"
                        style={{
                          backgroundColor: 'var(--bg-surface-low)',
                          borderColor: 'var(--border-hairline)',
                        }}
                      >
                        <div className="min-w-0">
                          <div className="text-xs font-semibold truncate">{app.target}</div>
                          <div className="text-[11px] truncate" style={{ color: 'var(--text-secondary)' }}>
                            {app.summary}
                          </div>
                        </div>
                        <button
                          type="button"
                          onClick={() => setActiveTab('Approvals')}
                          className="px-3 py-1 rounded-lg text-xs font-medium shrink-0"
                          style={{
                            backgroundColor: 'var(--accent-container)',
                            color: 'var(--accent-on-container)',
                          }}
                        >
                          Review
                        </button>
                      </div>
                    ))
                  )}
                </div>
              </div>
            )}
          </div>
        )}

        {activeTab === 'Campaigns' && (
          <div className="space-y-4">
            <div
              className="rounded-2xl border p-4 flex flex-wrap gap-2 items-center"
              style={{
                backgroundColor: 'var(--bg-surface-container)',
                borderColor: 'var(--border-hairline)',
              }}
            >
              <input
                type="text"
                placeholder="Campaign name"
                value={newCampName}
                onChange={(e) => setNewCampName(e.target.value)}
                className="flex-1 min-w-[180px] px-3 py-2 rounded-xl border text-xs bg-transparent"
                style={{ borderColor: 'var(--border-hairline)' }}
              />
              <input
                type="text"
                placeholder="Channel"
                value={newCampChannel}
                onChange={(e) => setNewCampChannel(e.target.value)}
                className="w-36 px-3 py-2 rounded-xl border text-xs bg-transparent"
                style={{ borderColor: 'var(--border-hairline)' }}
              />
              <input
                type="number"
                placeholder="Spend"
                value={newCampSpend}
                onChange={(e) => setNewCampSpend(e.target.value)}
                className="w-28 px-3 py-2 rounded-xl border text-xs bg-transparent"
                style={{ borderColor: 'var(--border-hairline)' }}
              />
              <button
                type="button"
                disabled={!newCampName.trim()}
                onClick={() => {
                  addMarketingCampaign({
                    name: newCampName.trim(),
                    channel: newCampChannel.trim() || 'Meta Ads',
                    status: 'ACTIVE',
                    spend: Number(newCampSpend) || 0,
                    impressions: 0,
                    clicks: 0,
                    leads: 0,
                    revenue: 0,
                  });
                  setNewCampName('');
                  setNewCampSpend('');
                }}
                className="flex items-center gap-1 px-4 py-2 rounded-xl text-xs font-medium disabled:opacity-40"
                style={{
                  backgroundColor: 'var(--accent-primary)',
                  color: 'var(--accent-on-primary)',
                }}
              >
                <Plus className="w-3.5 h-3.5" />
                <span>Add Campaign</span>
              </button>
            </div>

            <div
              className="rounded-2xl border overflow-x-auto"
              style={{
                backgroundColor: 'var(--bg-surface-container)',
                borderColor: 'var(--border-hairline)',
              }}
            >
              <table className="w-full text-xs text-left">
                <thead>
                  <tr className="border-b" style={{ borderColor: 'var(--border-hairline)', color: 'var(--text-secondary)' }}>
                    <th className="py-2.5 px-4">Campaign</th>
                    <th className="py-2.5 px-3">Channel</th>
                    <th className="py-2.5 px-3">Status</th>
                    <th className="py-2.5 px-3 text-right">Spend</th>
                    <th className="py-2.5 px-3 text-right">Clicks</th>
                    <th className="py-2.5 px-4 text-right">Leads</th>
                  </tr>
                </thead>
                <tbody className="divide-y" style={{ borderColor: 'var(--border-hairline)' }}>
                  {visibleCampaigns.length === 0 ? (
                    <tr>
                      <td colSpan={6} className="py-6 text-center" style={{ color: 'var(--text-secondary)' }}>
                        No campaigns recorded.
                      </td>
                    </tr>
                  ) : (
                    visibleCampaigns.map((c) => (
                      <tr key={c.id} className="hover:bg-white/5">
                        <td className="py-2.5 px-4 font-medium">{c.name}</td>
                        <td className="py-2.5 px-3">{c.channel}</td>
                        <td className="py-2.5 px-3">{c.status}</td>
                        <td className="py-2.5 px-3 text-right font-mono tabular-nums">
                          {c.spend.toFixed(2)}
                        </td>
                        <td className="py-2.5 px-3 text-right font-mono tabular-nums">
                          {c.clicks}
                        </td>
                        <td className="py-2.5 px-4 text-right font-mono tabular-nums">
                          {c.leads}
                        </td>
                      </tr>
                    ))
                  )}
                </tbody>
              </table>
            </div>
          </div>
        )}

        {activeTab === 'Leads' && (
          <div className="space-y-4">
            <div
              className="rounded-2xl border p-4 flex flex-wrap gap-2 items-center"
              style={{
                backgroundColor: 'var(--bg-surface-container)',
                borderColor: 'var(--border-hairline)',
              }}
            >
              <input
                type="text"
                placeholder="Lead name"
                value={newLeadName}
                onChange={(e) => setNewLeadName(e.target.value)}
                className="flex-1 min-w-[150px] px-3 py-2 rounded-xl border text-xs bg-transparent"
                style={{ borderColor: 'var(--border-hairline)' }}
              />
              <input
                type="text"
                placeholder="Phone"
                value={newLeadPhone}
                onChange={(e) => setNewLeadPhone(e.target.value)}
                className="w-36 px-3 py-2 rounded-xl border text-xs bg-transparent"
                style={{ borderColor: 'var(--border-hairline)' }}
              />
              <input
                type="email"
                placeholder="Email"
                value={newLeadEmail}
                onChange={(e) => setNewLeadEmail(e.target.value)}
                className="w-44 px-3 py-2 rounded-xl border text-xs bg-transparent"
                style={{ borderColor: 'var(--border-hairline)' }}
              />
              <button
                type="button"
                disabled={!newLeadName.trim()}
                onClick={() => {
                  addMarketingLead({
                    name: newLeadName.trim(),
                    phone: newLeadPhone.trim(),
                    email: newLeadEmail.trim(),
                    source: 'crm',
                    status: 'new',
                    notes: '',
                  });
                  setNewLeadName('');
                  setNewLeadPhone('');
                  setNewLeadEmail('');
                }}
                className="px-4 py-2 rounded-xl text-xs font-medium disabled:opacity-40"
                style={{
                  backgroundColor: 'var(--accent-primary)',
                  color: 'var(--accent-on-primary)',
                }}
              >
                Add Lead
              </button>
            </div>

            <div className="space-y-2">
              {visibleLeads.length === 0 ? (
                <div
                  className="rounded-2xl border p-6 text-center text-xs"
                  style={{
                    backgroundColor: 'var(--bg-surface-container)',
                    borderColor: 'var(--border-hairline)',
                    color: 'var(--text-secondary)',
                  }}
                >
                  No leads in CRM yet.
                </div>
              ) : (
                visibleLeads.map((lead) => (
                  <div
                    key={lead.id}
                    className="rounded-2xl border p-3.5 flex flex-wrap items-center justify-between gap-3"
                    style={{
                      backgroundColor: 'var(--bg-surface-container)',
                      borderColor: 'var(--border-hairline)',
                    }}
                  >
                    <div className="min-w-0">
                      <div className="text-xs font-semibold">{lead.name}</div>
                      <div className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>
                        {lead.phone || '—'} · {lead.email || '—'} · {lead.source} ·{' '}
                        {formatRelativeTime(lead.createdAt)}
                      </div>
                    </div>
                    <select
                      value={lead.status}
                      onChange={(e) =>
                        updateLeadStatus(lead.id, e.target.value as MarketingLead['status'])
                      }
                      className="px-2.5 py-1.5 rounded-xl border text-xs bg-transparent"
                      style={{ borderColor: 'var(--border-hairline)' }}
                    >
                      <option value="new">New</option>
                      <option value="contacted">Contacted</option>
                      <option value="qualified">Qualified</option>
                      <option value="enrolled">Enrolled</option>
                      <option value="lost">Lost</option>
                    </select>
                  </div>
                ))
              )}
            </div>
          </div>
        )}

        {activeTab === 'SEO' && (
          <div className="space-y-2.5">
            {visibleSeo.length === 0 ? (
              <div
                className="rounded-2xl border p-6 text-center text-xs"
                style={{
                  backgroundColor: 'var(--bg-surface-container)',
                  borderColor: 'var(--border-hairline)',
                  color: 'var(--text-secondary)',
                }}
              >
                No SEO keywords tracked. Enable DEMO data to preview keyword rankings.
              </div>
            ) : (
              visibleSeo.map((item) => (
                <div
                  key={item.id}
                  className="rounded-2xl border p-4 flex items-center justify-between gap-3"
                  style={{
                    backgroundColor: 'var(--bg-surface-container)',
                    borderColor: 'var(--border-hairline)',
                  }}
                >
                  <div>
                    <div className="text-xs font-semibold">{item.keyword}</div>
                    <div className="text-[11px] font-mono" style={{ color: 'var(--text-secondary)' }}>
                      {item.url} · Volume {item.searchVolume.toLocaleString()}
                    </div>
                  </div>
                  <div className="text-right font-mono tabular-nums text-xs">
                    <div className="font-semibold">Pos #{item.position}</div>
                    <div style={{ color: 'var(--text-secondary)' }}>{item.status}</div>
                  </div>
                </div>
              ))
            )}
          </div>
        )}

        {activeTab === 'Creative' && (
          <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
            {visibleCreatives.length === 0 ? (
              <div
                className="rounded-2xl border p-6 text-center text-xs md:col-span-2"
                style={{
                  backgroundColor: 'var(--bg-surface-container)',
                  borderColor: 'var(--border-hairline)',
                  color: 'var(--text-secondary)',
                }}
              >
                No ad creatives drafted yet.
              </div>
            ) : (
              visibleCreatives.map((c) => (
                <div
                  key={c.id}
                  className="rounded-2xl border p-4 space-y-2"
                  style={{
                    backgroundColor: 'var(--bg-surface-container)',
                    borderColor: 'var(--border-hairline)',
                  }}
                >
                  <div className="text-xs font-semibold">{c.headline}</div>
                  <div className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>
                    {c.channel} · {c.format} · {c.status}
                  </div>
                  <div className="text-xs">Angle: {c.angle}</div>
                </div>
              ))
            )}
          </div>
        )}

        {activeTab === 'Reports' && (
          <div className="space-y-3">
            {visibleReports.length === 0 ? (
              <div
                className="rounded-2xl border p-6 text-center text-xs"
                style={{
                  backgroundColor: 'var(--bg-surface-container)',
                  borderColor: 'var(--border-hairline)',
                  color: 'var(--text-secondary)',
                }}
              >
                No generated reports available.
              </div>
            ) : (
              visibleReports.map((rep) => (
                <div
                  key={rep.id}
                  className="rounded-2xl border p-4 space-y-1.5"
                  style={{
                    backgroundColor: 'var(--bg-surface-container)',
                    borderColor: 'var(--border-hairline)',
                  }}
                >
                  <div className="flex items-center justify-between text-xs font-semibold">
                    <span>{rep.title}</span>
                    <span style={{ color: 'var(--text-secondary)' }}>{rep.period}</span>
                  </div>
                  <p className="text-xs" style={{ color: 'var(--text-secondary)' }}>
                    {rep.summary}
                  </p>
                </div>
              ))
            )}
          </div>
        )}

        {activeTab === 'Agents' && (
          <div className="space-y-4">
            <div
              className="rounded-2xl border p-4 space-y-3"
              style={{
                backgroundColor: 'var(--bg-surface-container)',
                borderColor: 'var(--border-hairline)',
              }}
            >
              <div className="text-xs font-semibold">Run Marketing Intelligence Agent</div>
              <div className="flex flex-wrap gap-2">
                <input
                  type="text"
                  value={agentObjective}
                  onChange={(e) => setAgentObjective(e.target.value)}
                  placeholder="Objective (e.g. Audit CPL spikes and draft budget rebalance)"
                  className="flex-1 min-w-[220px] px-3 py-2 rounded-xl border text-xs bg-transparent"
                  style={{ borderColor: 'var(--border-hairline)' }}
                />
                <button
                  type="button"
                  onClick={() => {
                    runMarketingAgent(
                      'Campaign Intelligence Agent',
                      agentObjective || 'Analyze active campaign CPL & conversion trends',
                    );
                    setAgentObjective('');
                  }}
                  className="px-4 py-2 rounded-xl text-xs font-medium"
                  style={{
                    backgroundColor: 'var(--accent-primary)',
                    color: 'var(--accent-on-primary)',
                  }}
                >
                  Run Analysis
                </button>
              </div>
            </div>

            {marketing.agentRuns.map((run) => (
              <div
                key={run.id}
                className="rounded-2xl border p-4 space-y-1.5"
                style={{
                  backgroundColor: 'var(--bg-surface-container)',
                  borderColor: 'var(--border-hairline)',
                }}
              >
                <div className="flex items-center justify-between text-xs font-semibold">
                  <span>{run.agentName}</span>
                  <span style={{ color: 'var(--text-secondary)' }}>
                    {formatRelativeTime(run.ranAt)}
                  </span>
                </div>
                <div className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>
                  Objective: {run.objective}
                </div>
                <div className="text-xs pt-1">{run.output}</div>
              </div>
            ))}
          </div>
        )}

        {activeTab === 'Approvals' && (
          <div className="space-y-3">
            <div className="flex items-center justify-between">
              <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
                External writes require explicit approval before execution.
              </div>
              <button
                type="button"
                onClick={() =>
                  queueMarketingApproval({
                    actionType: 'CRM_SYNC',
                    target: 'Admissions CRM Pipeline',
                    summary: 'Sync verified qualified leads batch',
                    payloadPreview: '{"action":"sync_leads","dryRun":false}',
                  })
                }
                className="px-3 py-1.5 rounded-xl border text-xs font-medium"
                style={{ borderColor: 'var(--border-hairline)' }}
              >
                Queue Test Request
              </button>
            </div>

            {visibleApprovals.length === 0 ? (
              <div
                className="rounded-2xl border p-6 text-center text-xs"
                style={{
                  backgroundColor: 'var(--bg-surface-container)',
                  borderColor: 'var(--border-hairline)',
                  color: 'var(--text-secondary)',
                }}
              >
                No approval requests queued.
              </div>
            ) : (
              visibleApprovals.map((app) => (
                <div
                  key={app.id}
                  className="rounded-2xl border p-4 space-y-2.5"
                  style={{
                    backgroundColor: 'var(--bg-surface-container)',
                    borderColor: 'var(--border-hairline)',
                  }}
                >
                  <div className="flex items-center justify-between gap-2">
                    <div>
                      <div className="text-xs font-semibold">
                        {app.actionType} · {app.target}
                      </div>
                      <div className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>
                        {app.summary}
                      </div>
                    </div>
                    <span className="text-xs font-semibold">{app.status}</span>
                  </div>
                  <pre
                    className="p-2.5 rounded-xl text-[11px] font-mono overflow-x-auto"
                    style={{ backgroundColor: 'var(--bg-surface-low)' }}
                  >
                    {app.payloadPreview}
                  </pre>
                  {app.status === 'PENDING' && (
                    <div className="flex gap-2">
                      <button
                        type="button"
                        onClick={() => decideMarketingApproval(app.id, 'APPROVED')}
                        className="flex items-center gap-1 px-3 py-1.5 rounded-xl text-xs font-medium"
                        style={{
                          backgroundColor: 'var(--status-success)',
                          color: '#000',
                        }}
                      >
                        <Check className="w-3.5 h-3.5" />
                        <span>Approve</span>
                      </button>
                      <button
                        type="button"
                        onClick={() => decideMarketingApproval(app.id, 'REJECTED')}
                        className="flex items-center gap-1 px-3 py-1.5 rounded-xl border text-xs font-medium"
                        style={{ borderColor: 'var(--border-hairline)' }}
                      >
                        <X className="w-3.5 h-3.5" />
                        <span>Reject</span>
                      </button>
                    </div>
                  )}
                </div>
              ))
            )}
          </div>
        )}

        {activeTab === 'Integrations' && (
          <div className="space-y-4 max-w-2xl">
            <div className="text-xs font-semibold" style={{ color: 'var(--text-secondary)' }}>
              Meta Ads, Google Sheets and CRM credentials
            </div>

            {/* Meta Ads */}
            <div
              className="rounded-2xl border p-4 space-y-3"
              style={{
                backgroundColor: 'var(--bg-surface-container)',
                borderColor: 'var(--border-hairline)',
              }}
            >
              <div className="text-xs font-semibold">Meta Ads</div>
              <div className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>
                Graph API token + App ID unlock live sync and guarded budget/status writes.
              </div>
              <div className="space-y-2">
                <div>
                  <label className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>Meta access token (stored)</label>
                  <input
                    type="password"
                    value={marketing.credentials.metaAdsToken || ''}
                    onChange={(e) => updateMarketingCredentials({ metaAdsToken: e.target.value })}
                    placeholder="EAAB..."
                    className="w-full mt-1 px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
                    style={{ borderColor: 'var(--border-hairline)' }}
                  />
                </div>
                <div>
                  <label className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>Meta App ID (stored)</label>
                  <input
                    type="text"
                    value={marketing.credentials.metaAppId || ''}
                    onChange={(e) => updateMarketingCredentials({ metaAppId: e.target.value })}
                    placeholder="App ID..."
                    className="w-full mt-1 px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
                    style={{ borderColor: 'var(--border-hairline)' }}
                  />
                </div>
              </div>

              <div className="pt-2 border-t space-y-2.5" style={{ borderColor: 'var(--border-hairline)' }}>
                <div className="text-xs font-semibold">Ad account selection</div>
                <div className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>
                  Every Meta operation runs against ONE explicitly selected account. Without an explicit account, execution is rejected.
                </div>
                <div className="flex flex-wrap sm:flex-nowrap items-center gap-2">
                  <input
                    type="text"
                    aria-label="Meta Ad Account ID"
                    value={effectiveAdAccountId}
                    onChange={(e) => handleAdAccountChange(e.target.value)}
                    onBlur={() => {
                      const normalized = normalizeAdAccountId(effectiveAdAccountId);
                      if (normalized && normalized !== effectiveAdAccountId) {
                        handleAdAccountChange(normalized);
                      }
                    }}
                    placeholder="act_1234567890"
                    className="flex-1 min-w-[180px] px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
                    style={{ borderColor: 'var(--border-hairline)' }}
                  />
                  <button
                    type="button"
                    disabled={accountsLoading}
                    onClick={() => void handleListAccessibleAccounts()}
                    className="flex items-center gap-1.5 px-3.5 py-2 rounded-xl border text-xs font-medium whitespace-nowrap hover:bg-white/5 disabled:opacity-50"
                    style={{ borderColor: 'var(--border-hairline)' }}
                  >
                    {accountsLoading ? (
                      <Loader2 className="w-3.5 h-3.5 animate-spin" />
                    ) : (
                      <RefreshCw className="w-3.5 h-3.5" />
                    )}
                    <span>{accountsLoading ? 'Loading accounts...' : 'List accessible ad accounts'}</span>
                  </button>
                </div>

                {accountsMessage && (
                  <div
                    role="status"
                    className="flex items-start gap-2 rounded-xl border px-3 py-2 text-xs"
                    style={{
                      borderColor:
                        accountsMessage.tone === 'error'
                          ? 'var(--status-error)'
                          : accountsMessage.tone === 'success'
                            ? 'var(--status-success)'
                            : 'var(--border-hairline)',
                      backgroundColor:
                        accountsMessage.tone === 'error'
                          ? 'rgba(186, 26, 26, 0.1)'
                          : 'var(--bg-surface-low)',
                      color:
                        accountsMessage.tone === 'error'
                          ? 'var(--status-error)'
                          : accountsMessage.tone === 'success'
                            ? 'var(--status-success)'
                            : 'var(--text-primary)',
                    }}
                  >
                    {accountsMessage.tone === 'error' ? (
                      <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
                    ) : (
                      <CheckCircle2 className="w-4 h-4 shrink-0 mt-0.5" />
                    )}
                    <span className="leading-relaxed">{accountsMessage.text}</span>
                  </div>
                )}

                {accessibleAccounts.length > 0 && (
                  <div className="space-y-1.5 pt-1">
                    {accessibleAccounts.map((acct) => {
                      const selected = normalizeAdAccountId(effectiveAdAccountId) === acct.id;
                      return (
                        <button
                          key={acct.id}
                          type="button"
                          onClick={() => {
                            handleAdAccountChange(acct.id);
                            setAccountsMessage({
                              tone: 'success',
                              text: `Selected ad account ${acct.name} (${acct.id}).`,
                            });
                          }}
                          className="w-full flex items-center justify-between gap-2 px-3 py-2 rounded-xl border text-left text-xs hover:bg-white/5"
                          style={{
                            borderColor: selected
                              ? 'var(--accent-primary)'
                              : 'var(--border-hairline)',
                            backgroundColor: selected
                              ? 'var(--accent-container)'
                              : 'var(--bg-surface-low)',
                          }}
                        >
                          <div className="min-w-0">
                            <div className="font-medium truncate">{acct.name}</div>
                            <div
                              className="text-[11px] font-mono truncate"
                              style={{ color: 'var(--text-secondary)' }}
                            >
                              {acct.id} · {acct.currency} · {acct.statusLabel}
                            </div>
                          </div>
                          {selected && <Check className="w-4 h-4 shrink-0" />}
                        </button>
                      );
                    })}
                  </div>
                )}

                <label className="flex items-center justify-between text-xs pt-1 cursor-pointer">
                  <span>Use saved default Meta Ad Account</span>
                  <input
                    type="checkbox"
                    checked={useDefaultAdAccount}
                    onChange={(e) =>
                      updateMarketingCredentials({ useDefaultAdAccount: e.target.checked })
                    }
                    className="w-4 h-4 accent-[#0B57D0]"
                  />
                </label>
              </div>
            </div>

            {/* Google Sheets / CRM */}
            <div
              className="rounded-2xl border p-4 space-y-3"
              style={{
                backgroundColor: 'var(--bg-surface-container)',
                borderColor: 'var(--border-hairline)',
              }}
            >
              <div className="text-xs font-semibold">Google Sheets / CRM</div>
              <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                <div>
                  <label className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>Google access token</label>
                  <input
                    type="password"
                    value={marketing.credentials.googleAccessToken || ''}
                    onChange={(e) => updateMarketingCredentials({ googleAccessToken: e.target.value })}
                    placeholder="OAuth token..."
                    className="w-full mt-1 px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
                    style={{ borderColor: 'var(--border-hairline)' }}
                  />
                </div>
                <div>
                  <label className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>Sheets spreadsheet ID</label>
                  <input
                    type="text"
                    value={marketing.credentials.sheetsSpreadsheetId || ''}
                    onChange={(e) => updateMarketingCredentials({ sheetsSpreadsheetId: e.target.value })}
                    placeholder="Spreadsheet ID..."
                    className="w-full mt-1 px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
                    style={{ borderColor: 'var(--border-hairline)' }}
                  />
                </div>
                <div>
                  <label className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>CRM API key</label>
                  <input
                    type="password"
                    value={marketing.credentials.crmApiKey || ''}
                    onChange={(e) => updateMarketingCredentials({ crmApiKey: e.target.value })}
                    placeholder="API key..."
                    className="w-full mt-1 px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
                    style={{ borderColor: 'var(--border-hairline)' }}
                  />
                </div>
                <div>
                  <label className="text-[11px]" style={{ color: 'var(--text-secondary)' }}>CRM base URL</label>
                  <input
                    type="text"
                    value={marketing.credentials.crmWebhookUrl || ''}
                    onChange={(e) => updateMarketingCredentials({ crmWebhookUrl: e.target.value })}
                    placeholder="https://crm.example.com"
                    className="w-full mt-1 px-3 py-2 rounded-xl border text-xs font-mono bg-transparent"
                    style={{ borderColor: 'var(--border-hairline)' }}
                  />
                </div>
              </div>
            </div>

            {/* Actions */}
            <div className="flex flex-wrap gap-2 pt-2">
              <button
                type="button"
                onClick={handleSaveCredentials}
                className="px-4 py-2 rounded-xl text-xs font-medium"
                style={{
                  backgroundColor: 'var(--accent-primary)',
                  color: 'var(--accent-on-primary)',
                }}
              >
                Save credentials
              </button>
              <button
                type="button"
                disabled={syncLoading}
                onClick={() => void handleSyncMetaNow()}
                className="flex items-center gap-1.5 px-4 py-2 rounded-xl border text-xs font-medium hover:bg-white/5 disabled:opacity-50"
                style={{ borderColor: 'var(--border-hairline)' }}
              >
                {syncLoading ? (
                  <Loader2 className="w-3.5 h-3.5 animate-spin" />
                ) : (
                  <RefreshCw className="w-3.5 h-3.5" />
                )}
                <span>{syncLoading ? 'Syncing Meta...' : 'Sync Meta now'}</span>
              </button>
              <button
                type="button"
                onClick={() => cacheFileInputRef.current?.click()}
                className="px-4 py-2 rounded-xl border text-xs font-medium hover:bg-white/5"
                style={{ borderColor: 'var(--border-hairline)' }}
              >
                Import credentials from cache file
              </button>
              <input
                ref={cacheFileInputRef}
                type="file"
                accept=".json,.env,.txt,application/json,text/plain"
                onChange={handleImportCacheFile}
                className="hidden"
              />
            </div>

            {integrationStatus && (
              <div
                role="status"
                className="flex flex-wrap items-center justify-between gap-2 rounded-xl border px-3.5 py-2.5 text-xs"
                style={{
                  borderColor:
                    integrationStatus.tone === 'error'
                      ? 'var(--status-error)'
                      : integrationStatus.tone === 'success'
                        ? 'var(--status-success)'
                        : 'var(--border-hairline)',
                  backgroundColor:
                    integrationStatus.tone === 'error'
                      ? 'rgba(186, 26, 26, 0.1)'
                      : 'var(--bg-surface-container)',
                  color:
                    integrationStatus.tone === 'error'
                      ? 'var(--status-error)'
                      : integrationStatus.tone === 'success'
                        ? 'var(--status-success)'
                        : 'var(--text-primary)',
                }}
              >
                <div className="flex items-start gap-2 min-w-0">
                  {integrationStatus.tone === 'error' ? (
                    <AlertCircle className="w-4 h-4 shrink-0 mt-0.5" />
                  ) : (
                    <CheckCircle2 className="w-4 h-4 shrink-0 mt-0.5" />
                  )}
                  <span className="leading-relaxed">{integrationStatus.text}</span>
                </div>
                {integrationStatus.showCampaignsLink && (
                  <button
                    type="button"
                    onClick={() => setActiveTab('Campaigns')}
                    className="px-3 py-1 rounded-lg text-xs font-medium shrink-0"
                    style={{
                      backgroundColor: 'var(--accent-container)',
                      color: 'var(--accent-on-container)',
                    }}
                  >
                    View Campaigns
                  </button>
                )}
              </div>
            )}
          </div>
        )}

        {activeTab === 'Settings' && (
          <div
            className="rounded-2xl border p-5 space-y-4"
            style={{
              backgroundColor: 'var(--bg-surface-container)',
              borderColor: 'var(--border-hairline)',
            }}
          >
            <div className="flex items-center justify-between">
              <div>
                <div className="text-sm font-semibold">DEMO Sample Data Mode</div>
                <div className="text-xs" style={{ color: 'var(--text-secondary)' }}>
                  Demo records are strictly separated and labelled DEMO across all views.
                </div>
              </div>
              <input
                type="checkbox"
                checked={marketing.includeDemo}
                onChange={(e) => toggleMarketingDemo(e.target.checked)}
                className="w-4 h-4 accent-[#0B57D0]"
              />
            </div>
            <div className="flex flex-wrap gap-2">
              <button
                type="button"
                onClick={loadDemoMarketingData}
                className="px-4 py-2 rounded-xl text-xs font-medium"
                style={{
                  backgroundColor: 'var(--accent-primary)',
                  color: 'var(--accent-on-primary)',
                }}
              >
                Load DEMO Samples
              </button>
              <button
                type="button"
                onClick={clearDemoMarketingData}
                className="px-4 py-2 rounded-xl border text-xs font-medium"
                style={{ borderColor: 'var(--border-hairline)' }}
              >
                Clear DEMO Data
              </button>
            </div>
          </div>
        )}
      </div>
    </div>
  );
};
