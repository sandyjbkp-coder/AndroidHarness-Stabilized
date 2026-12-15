import test from 'node:test';
import assert from 'node:assert/strict';
import {
  fetchAccessibleAdAccounts,
  normalizeAdAccountId,
  parseCredentialsCacheText,
  parseMetaAdAccountsResponse,
  parseMetaCampaignsResponse,
  syncMetaAdAccount,
  validateMetaCredentials,
} from './metaAdsService';

test('normalizeAdAccountId normalizes numeric IDs and act_ prefixes', () => {
  assert.equal(normalizeAdAccountId('1883619811828291'), 'act_1883619811828291');
  assert.equal(normalizeAdAccountId('act_1883619811828291'), 'act_1883619811828291');
  assert.equal(normalizeAdAccountId('ACT_998877'), 'act_998877');
  assert.equal(normalizeAdAccountId('   '), '');
});

test('validateMetaCredentials enforces token and explicit ad account ID', () => {
  const missingToken = validateMetaCredentials({ accessToken: '', adAccountId: 'act_123', requireAccount: true });
  assert.equal(missingToken.ok, false);

  const missingAccount = validateMetaCredentials({ accessToken: 'EAAB_test', adAccountId: '', requireAccount: true });
  assert.equal(missingAccount.ok, false);

  const badFormat = validateMetaCredentials({ accessToken: 'EAAB_test', adAccountId: 'invalid_acc', requireAccount: true });
  assert.equal(badFormat.ok, false);

  const valid = validateMetaCredentials({ accessToken: 'EAAB_test', adAccountId: '12345678', requireAccount: true });
  assert.equal(valid.ok, true);
  if (valid.ok) {
    assert.equal(valid.adAccountId, 'act_12345678');
  }
});

test('parseMetaAdAccountsResponse extracts normalized account entries', () => {
  const accounts = parseMetaAdAccountsResponse({
    data: [
      {
        id: 'act_1883619811828291',
        account_id: '1883619811828291',
        name: 'Colleges18 Admissions',
        currency: 'INR',
        account_status: 1,
      },
      {
        account_id: '555000111',
        name: 'Secondary Brand',
        currency: 'USD',
        account_status: 2,
      },
    ],
  });

  assert.equal(accounts.length, 2);
  assert.equal(accounts[0].id, 'act_1883619811828291');
  assert.equal(accounts[0].statusLabel, 'ACTIVE');
  assert.equal(accounts[1].id, 'act_555000111');
  assert.equal(accounts[1].statusLabel, 'DISABLED');
});

test('parseMetaCampaignsResponse parses campaign metrics and leads', () => {
  const campaigns = parseMetaCampaignsResponse({
    data: [
      {
        id: '120201',
        name: 'MBA Fall Admissions',
        effective_status: 'ACTIVE',
        insights: {
          data: [
            {
              spend: '450.75',
              impressions: '12500',
              clicks: '380',
              actions: [{ action_type: 'lead', value: '42' }],
              action_values: [{ action_type: 'purchase', value: '1200' }],
            },
          ],
        },
      },
    ],
  });

  assert.equal(campaigns.length, 1);
  assert.equal(campaigns[0].name, 'MBA Fall Admissions');
  assert.equal(campaigns[0].channel, 'Meta Ads');
  assert.equal(campaigns[0].status, 'ACTIVE');
  assert.equal(campaigns[0].spend, 450.75);
  assert.equal(campaigns[0].impressions, 12500);
  assert.equal(campaigns[0].clicks, 380);
  assert.equal(campaigns[0].leads, 42);
  assert.equal(campaigns[0].revenue, 1200);
});

test('fetchAccessibleAdAccounts and syncMetaAdAccount handle API responses and errors', async () => {
  const mockFetchOk = (async (url: string | URL | Request) => {
    const str = String(url);
    if (str.includes('/me/adaccounts')) {
      return new Response(
        JSON.stringify({
          data: [{ id: 'act_999', account_id: '999', name: 'Test Acct', currency: 'INR', account_status: 1 }],
        }),
        { status: 200 },
      );
    }
    return new Response(
      JSON.stringify({
        data: [
          {
            id: 'c1',
            name: 'Live Camp',
            effective_status: 'ACTIVE',
            insights: { data: [{ spend: '100', impressions: '2000', clicks: '50', actions: [{ action_type: 'lead', value: '8' }] }] },
          },
        ],
      }),
      { status: 200 },
    );
  }) as typeof fetch;

  const accts = await fetchAccessibleAdAccounts('EAAB_valid', mockFetchOk);
  assert.equal(accts.length, 1);
  assert.equal(accts[0].id, 'act_999');

  const synced = await syncMetaAdAccount('EAAB_valid', '999', mockFetchOk);
  assert.equal(synced.adAccountId, 'act_999');
  assert.equal(synced.campaigns.length, 1);
  assert.equal(synced.totalSpend, 100);
  assert.equal(synced.totalLeads, 8);

  const mockFetchErr = (async () =>
    new Response(
      JSON.stringify({ error: { message: 'Invalid OAuth access token.', code: 190 } }),
      { status: 400 },
    )) as typeof fetch;

  await assert.rejects(
    () => fetchAccessibleAdAccounts('bad_token', mockFetchErr),
    /code 190.*Invalid OAuth access token/,
  );
});

test('parseCredentialsCacheText supports JSON and KEY=VALUE cache files', () => {
  const jsonRes = parseCredentialsCacheText(
    JSON.stringify({
      meta_access_token: 'EAAB_from_json',
      meta_app_id: '123456',
      ad_account_id: '1883619811828291',
      sheets_spreadsheet_id: 'sheet_abc',
    }),
  );
  assert.equal(jsonRes.ok, true);
  if (jsonRes.ok) {
    assert.equal(jsonRes.patch.metaAdsToken, 'EAAB_from_json');
    assert.equal(jsonRes.patch.metaAppId, '123456');
    assert.equal(jsonRes.patch.adAccountId, 'act_1883619811828291');
    assert.equal(jsonRes.patch.sheetsSpreadsheetId, 'sheet_abc');
  }

  const envRes = parseCredentialsCacheText(`
    META_ACCESS_TOKEN="EAAB_from_env"
    AD_ACCOUNT_ID=act_445566
    CRM_BASE_URL=https://crm.colleges18.com
  `);
  assert.equal(envRes.ok, true);
  if (envRes.ok) {
    assert.equal(envRes.patch.metaAdsToken, 'EAAB_from_env');
    assert.equal(envRes.patch.adAccountId, 'act_445566');
    assert.equal(envRes.patch.crmWebhookUrl, 'https://crm.colleges18.com');
  }
});
