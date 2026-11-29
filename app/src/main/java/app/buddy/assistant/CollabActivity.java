package app.buddy.assistant;

import android.app.Dialog;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

import static app.buddy.assistant.Ui.*;

/**
 * Settings -> Agents and models -> Multi-Model Collaboration ("多模型协同"):
 * Master switch, default workflow mode, participating agents allowlist,
 * role assignment (Brain / Hand / Reviewer), and inter-model discussion controls.
 */
public class CollabActivity extends Screen {
    private LinearLayout body;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 4), dp(this, 4), dp(this, 16), dp(this, 4));
        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);
        TextView t = title(this, getString(R.string.collab_title), 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());
        root.addView(top, full());

        ScrollView sv = new ScrollView(this);
        body = column(this);
        body.setPaddingRelative(dp(this, 20), dp(this, 4), dp(this, 20), dp(this, 32));
        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        frame.addView(root);
        setContentView(protect(frame));
    }

    @Override
    protected void onResume() {
        super.onResume();
        Models.refresh(this, () -> runOnUiThread(this::render));
        render();
    }

    private void render() {
        if (body == null) return;
        body.removeAllViews();

        TextView lead = text(this, getString(R.string.collab_lead), 14, TEXT2);
        lead.setPaddingRelative(0, dp(this, 4), 0, dp(this, 12));
        body.addView(lead, full());

        final boolean enabled = Prefs.collabEnabled(this);
        final Collab.Config cfg = Collab.loadConfig(this);
        final List<String> ready = Collab.signedInAgents(this);

        // ---- Master switch & Default Mode
        LinearLayout mainCard = cardLayout();
        mainCard.setPaddingRelative(dp(this, 16), dp(this, 8), dp(this, 16), dp(this, 14));
        mainCard.addView(switchRow(this,
                getString(R.string.collab_master_switch),
                getString(R.string.collab_master_info),
                enabled,
                on -> {
                    Prefs.setCollabEnabled(this, on);
                    ChatHub.get(this).changed();
                    render();
                }), full());

        if (enabled) {
            View div = divider();
            LinearLayout.LayoutParams dlp = lineParams();
            dlp.topMargin = dp(this, 6);
            dlp.bottomMargin = dp(this, 10);
            mainCard.addView(div, dlp);

            mainCard.addView(fieldLabel(getString(R.string.collab_default_mode), null), full());
            LinearLayout seg = segmented(this, new String[][]{
                    {Collab.MODE_BRAIN_HAND, getString(R.string.collab_mode_brain_hand_short)},
                    {Collab.MODE_ROUNDTABLE, getString(R.string.collab_mode_roundtable_short)},
                    {Collab.MODE_AUTO, getString(R.string.collab_mode_auto_short)}
            }, Prefs.collabMode(this), false, m -> {
                Prefs.setCollabMode(this, m);
                render();
            });
            mainCard.addView(seg, topGap(8));
            mainCard.addView(text(this, modeExplain(Prefs.collabMode(this)), 13, MUTED), topGap(8));
        }
        body.addView(mainCard, full());

        if (!enabled) return;

        // ---- Participating agents
        TextView partTitle = sectionLabel(this, getString(R.string.collab_participants_title));
        partTitle.setPaddingRelative(0, dp(this, 18), 0, dp(this, 8));
        body.addView(partTitle, full());

        LinearLayout partCard = cardLayout();
        partCard.setPaddingRelative(dp(this, 16), dp(this, 8), dp(this, 16), dp(this, 8));
        boolean firstPart = true;
        for (Account acc : Account.ALL) {
            final String agent = acc.agent;
            boolean isReady = ready.contains(agent);
            boolean on = isReady && cfg.allowedAgents.contains(agent);
            if (!firstPart) partCard.addView(divider(), lineParams());
            firstPart = false;
            String sub = isReady
                    ? (on ? getString(R.string.collab_agent_ready_on) : getString(R.string.collab_agent_ready_off))
                    : getString(R.string.agents_not_set_up);
            LinearLayout sw = switchRow(this, acc.name(), sub, on, pick -> {
                if (!isReady) {
                    Toast.makeText(this, R.string.collab_agent_need_signin, Toast.LENGTH_SHORT).show();
                    render();
                    return;
                }
                if (pick) cfg.allowedAgents.add(agent);
                else cfg.allowedAgents.remove(agent);
                Collab.saveConfig(this, cfg);
                render();
            });
            if (!isReady) sw.setAlpha(0.55f);
            partCard.addView(sw, full());
        }
        body.addView(partCard, full());

        // ---- Team Role Assignment
        TextView rolesTitle = sectionLabel(this, getString(R.string.collab_roles_title));
        rolesTitle.setPaddingRelative(0, dp(this, 18), 0, dp(this, 8));
        body.addView(rolesTitle, full());

        LinearLayout rolesCard = cardLayout();
        String[] roleKeys = {Collab.ROLE_BRAIN, Collab.ROLE_HAND, Collab.ROLE_REVIEWER, Collab.ROLE_FAST};
        for (int i = 0; i < roleKeys.length; i++) {
            final String rk = roleKeys[i];
            if (i > 0) rolesCard.addView(divider(), lineParams());
            final Collab.RoleSpec rs = cfg.roles.get(rk);
            rolesCard.addView(specRow(false, rk, rs, cfg, ready), full());
        }
        rolesCard.addView(divider(), lineParams());
        LinearLayout resetRow = row(this);
        resetRow.setGravity(Gravity.CENTER_VERTICAL);
        resetRow.setPaddingRelative(dp(this, 16), dp(this, 12), dp(this, 16), dp(this, 12));
        resetRow.setBackgroundResource(ripple(this, false));
        resetRow.addView(icon(this, R.drawable.ms_restart_alt, ACCENT_TEXT, 18));
        TextView rt = text(this, getString(R.string.collab_reset_roles), 14, ACCENT_TEXT);
        rt.setTypeface(sans(this, 600));
        rt.setPaddingRelative(dp(this, 10), 0, 0, 0);
        resetRow.addView(rt, weight1());
        resetRow.setOnClickListener(v -> {
            Collab.resetConfig(this);
            Toast.makeText(this, R.string.collab_reset_done, Toast.LENGTH_SHORT).show();
            render();
        });
        rolesCard.addView(resetRow, full());
        body.addView(rolesCard, full());

        // ---- Difficulty-tier routing
        TextView tierTitle = sectionLabel(this, getString(R.string.collab_tiers_title));
        tierTitle.setPaddingRelative(0, dp(this, 18), 0, dp(this, 8));
        body.addView(tierTitle, full());

        LinearLayout tierCard = cardLayout();
        LinearLayout tierTop = column(this);
        tierTop.setPaddingRelative(dp(this, 16), dp(this, 8), dp(this, 16), dp(this, 8));
        tierTop.addView(switchRow(this,
                getString(R.string.collab_tier_routing_switch),
                getString(R.string.collab_tier_routing_info),
                Prefs.collabTierRouting(this),
                on -> {
                    Prefs.setCollabTierRouting(this, on);
                    render();
                }), full());
        tierCard.addView(tierTop, full());

        if (Prefs.collabTierRouting(this)) {
            String[] tierKeys = {Collab.TIER_FAST, Collab.TIER_STANDARD, Collab.TIER_DEEP};
            for (String tk : tierKeys) {
                tierCard.addView(divider(), lineParams());
                final Collab.RoleSpec ts = cfg.tiers.get(tk);
                tierCard.addView(specRow(true, tk, ts, cfg, ready), full());
            }
        }
        body.addView(tierCard, full());

        // ---- Inter-model communication & Safety
        TextView commTitle = sectionLabel(this, getString(R.string.collab_comm_title));
        commTitle.setPaddingRelative(0, dp(this, 18), 0, dp(this, 8));
        body.addView(commTitle, full());

        LinearLayout commCard = cardLayout();
        commCard.setPaddingRelative(dp(this, 16), dp(this, 8), dp(this, 16), dp(this, 14));
        commCard.addView(switchRow(this,
                getString(R.string.collab_auto_review_switch),
                getString(R.string.collab_auto_review_info),
                Prefs.collabAutoReview(this),
                on -> {
                    Prefs.setCollabAutoReview(this, on);
                    render();
                }), full());

        View d0 = divider();
        LinearLayout.LayoutParams d0p = lineParams();
        d0p.topMargin = dp(this, 4);
        d0p.bottomMargin = dp(this, 4);
        commCard.addView(d0, d0p);

        commCard.addView(switchRow(this,
                getString(R.string.collab_discuss_switch),
                getString(R.string.collab_discuss_info),
                Prefs.collabDiscuss(this),
                on -> {
                    Prefs.setCollabDiscuss(this, on);
                    render();
                }), full());

        if (Prefs.collabDiscuss(this)) {
            View d1 = divider();
            LinearLayout.LayoutParams dlp = lineParams();
            dlp.topMargin = dp(this, 4);
            dlp.bottomMargin = dp(this, 10);
            commCard.addView(d1, dlp);

            commCard.addView(fieldLabel(getString(R.string.collab_max_rounds), null), full());
            commCard.addView(segmented(this, new String[][]{
                    {"1", "1"}, {"2", "2"}, {"3", "3"}, {"4", "4"}, {"5", "5"}
            }, String.valueOf(Prefs.collabMaxRounds(this)), false, v -> {
                try {
                    Prefs.setCollabMaxRounds(this, Integer.parseInt(v));
                } catch (Exception ignored) {
                }
                render();
            }), topGap(8));
        }

        View d2 = divider();
        LinearLayout.LayoutParams d2p = lineParams();
        d2p.topMargin = dp(this, 12);
        d2p.bottomMargin = dp(this, 4);
        commCard.addView(d2, d2p);

        commCard.addView(switchRow(this,
                getString(R.string.collab_write_project_switch),
                getString(R.string.collab_write_project_info),
                Prefs.collabWriteProject(this),
                on -> {
                    Prefs.setCollabWriteProject(this, on);
                    render();
                }), full());
        body.addView(commCard, full());
    }

    private LinearLayout cardLayout() {
        LinearLayout c = column(this);
        c.setBackground(rounded(this, CARD, 16));
        return c;
    }

    private View fieldLabel(String s, String right) {
        LinearLayout r = row(this);
        r.addView(title(this, s, 15), weight1());
        if (right != null) r.addView(monoText(this, right, 12, MUTED));
        return r;
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(LINE);
        return v;
    }

    private LinearLayout.LayoutParams lineParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 1));
        p.leftMargin = p.rightMargin = dp(this, 16);
        return p;
    }

    private LinearLayout.LayoutParams topGap(int dpv) {
        LinearLayout.LayoutParams p = full();
        p.topMargin = dp(this, dpv);
        return p;
    }

    private View specRow(final boolean isTier, final String key, final Collab.RoleSpec rs,
                         final Collab.Config cfg, final List<String> ready) {
        LinearLayout r = row(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(this, 16), dp(this, 12), dp(this, 14), dp(this, 12));
        r.setBackgroundResource(ripple(this, false));

        LinearLayout col = column(this);
        String rowTitle = (isTier ? Collab.tierEmoji(key) + " " + tierName(key)
                : Collab.roleEmoji(key) + " " + roleName(key));
        col.addView(title(this, rowTitle, 15));

        String ag = rs == null ? "" : rs.agent;
        String mod = rs == null ? "" : rs.model;
        String eff = rs == null ? "" : rs.effort;
        String modelLabel = mod.isEmpty()
                ? getString(R.string.collab_role_agent_default)
                : Models.label(ag, mod);
        String summary = Collab.agentLabel(ag) + " · " + modelLabel
                + (eff.isEmpty() ? "" : " · " + Models.effortDisplay(eff));
        boolean ok = ready.contains(ag) && cfg.allowedAgents.contains(ag);
        if (!ok) summary += " (" + getString(R.string.collab_unavailable) + ")";
        TextView sub = text(this, summary, 13, ok ? ACCENT_TEXT : ERR);
        sub.setPaddingRelative(0, dp(this, 2), 0, 0);
        col.addView(sub);

        String fallbackSpec = isTier ? Collab.defaultTierSpecialty(key) : Collab.defaultSpecialty(key);
        String specText = rs == null || rs.specialty.isEmpty() ? fallbackSpec : rs.specialty;
        TextView specTv = text(this, specText, 12, MUTED);
        specTv.setPaddingRelative(0, dp(this, 2), 0, 0);
        col.addView(specTv);

        r.addView(col, weight1());
        r.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 22));
        r.setOnClickListener(v -> editSpecSheet(isTier, key));
        return r;
    }

    private void editSpecSheet(final boolean isTier, final String key) {
        final Collab.Config cfg = Collab.loadConfig(this);
        final Collab.RoleSpec existing = isTier ? cfg.tiers.get(key) : cfg.roles.get(key);
        final String fallbackSpec = isTier ? Collab.defaultTierSpecialty(key) : Collab.defaultSpecialty(key);
        final Collab.RoleSpec cur = existing != null
                ? existing.copy()
                : new Collab.RoleSpec(key, "agy", "", "", fallbackSpec);
        final List<String> ready = Collab.signedInAgents(this);

        LinearLayout c = column(this);
        String sheetTitle = isTier ? Collab.tierEmoji(key) + " " + tierName(key)
                : Collab.roleEmoji(key) + " " + roleName(key);
        c.addView(title(this, sheetTitle, 18));
        TextView hint = text(this, isTier ? tierDesc(key) : roleDesc(key), 13, MUTED);
        hint.setPaddingRelative(0, dp(this, 4), 0, dp(this, 12));
        c.addView(hint, full());

        final Dialog[] d = new Dialog[1];

        c.addView(fieldLabel(getString(R.string.collab_pick_agent), null), full());
        LinearLayout agentBox = column(this);
        agentBox.setPaddingRelative(0, dp(this, 4), 0, dp(this, 8));
        final TextView modelSummary = text(this, "", 13, ACCENT_TEXT);
        final TextView effortSummary = text(this, "", 13, ACCENT_TEXT);

        final Runnable updateSummaries = () -> {
            String mLabel = cur.model.isEmpty()
                    ? getString(R.string.collab_role_agent_default)
                    : Models.label(cur.agent, cur.model);
            modelSummary.setText(mLabel);
            effortSummary.setText(cur.effort.isEmpty()
                    ? getString(R.string.models_effort_auto)
                    : Models.effortDisplay(cur.effort));
        };

        final Runnable[] rebuildAgents = new Runnable[1];
        rebuildAgents[0] = () -> {
            agentBox.removeAllViews();
            for (Account acc : Account.ALL) {
                final String ag = acc.agent;
                if (!ready.contains(ag) && !ag.equals(cur.agent)) continue;
                boolean selected = ag.equals(cur.agent);
                boolean allowed = cfg.allowedAgents.contains(ag);
                LinearLayout row = row(this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPaddingRelative(dp(this, 4), dp(this, 8), dp(this, 4), dp(this, 8));
                row.setBackgroundResource(ripple(this, false));
                row.addView(radio(this, selected));
                LinearLayout tc = column(this);
                tc.setPaddingRelative(dp(this, 10), 0, 0, 0);
                tc.addView(title(this, acc.name(), 15));
                if (!allowed || !ready.contains(ag)) {
                    tc.addView(text(this, getString(R.string.collab_unavailable), 12, ERR));
                }
                row.addView(tc, weight1());
                row.setOnClickListener(v -> {
                    if (!ag.equals(cur.agent)) {
                        cur.agent = ag;
                        cur.model = "";
                        cur.effort = "";
                    }
                    rebuildAgents[0].run();
                    updateSummaries.run();
                });
                agentBox.addView(row, full());
            }
        };
        rebuildAgents[0].run();
        c.addView(agentBox, full());

        // Model row
        LinearLayout modelRow = row(this);
        modelRow.setGravity(Gravity.CENTER_VERTICAL);
        modelRow.setPaddingRelative(dp(this, 4), dp(this, 10), dp(this, 4), dp(this, 10));
        modelRow.setBackgroundResource(ripple(this, false));
        LinearLayout mc = column(this);
        mc.addView(title(this, getString(R.string.collab_pick_model), 15));
        mc.addView(modelSummary);
        modelRow.addView(mc, weight1());
        modelRow.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 20));
        modelRow.setOnClickListener(v -> modelSheet(this, cur.agent, cur.model,
                getString(R.string.collab_role_agent_default), pick -> {
                    cur.model = pick;
                    cur.effort = "";
                    updateSummaries.run();
                }));
        c.addView(modelRow, full());

        // Effort row
        LinearLayout effRow = row(this);
        effRow.setGravity(Gravity.CENTER_VERTICAL);
        effRow.setPaddingRelative(dp(this, 4), dp(this, 10), dp(this, 4), dp(this, 10));
        effRow.setBackgroundResource(ripple(this, false));
        LinearLayout ec = column(this);
        ec.addView(title(this, getString(R.string.chat_effort), 15));
        ec.addView(effortSummary);
        effRow.addView(ec, weight1());
        effRow.addView(icon(this, R.drawable.ms_chevron_right, MUTED, 20));
        effRow.setOnClickListener(v -> {
            String[][] effs = Models.effortsFor(cur.agent, cur.model);
            if (effs == null || effs.length <= 1) {
                Toast.makeText(this, R.string.collab_effort_unsupported, Toast.LENGTH_SHORT).show();
                return;
            }
            pickEffortForRole(cur, effs, updateSummaries);
        });
        c.addView(effRow, full());
        updateSummaries.run();

        // Specialty field
        View spLbl = fieldLabel(getString(R.string.collab_specialty_label), null);
        spLbl.setPaddingRelative(0, dp(this, 10), 0, dp(this, 4));
        c.addView(spLbl, full());
        final EditText specEt = new EditText(this);
        specEt.setText(cur.specialty);
        specEt.setTextColor(TEXT);
        specEt.setHintTextColor(MUTED);
        specEt.setTextSize(13.5f);
        specEt.setPaddingRelative(dp(this, 12), dp(this, 10), dp(this, 12), dp(this, 10));
        specEt.setBackground(outlined(this, BG, 12, OUTLINE, 1));
        c.addView(specEt, full());

        Button save = button(this, getString(R.string.collab_save_role), true);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 48));
        sp.topMargin = dp(this, 14);
        save.setOnClickListener(v -> {
            String sText = specEt.getText().toString().trim();
            cur.specialty = sText.isEmpty() ? fallbackSpec : sText;
            if (isTier) cfg.tiers.put(key, cur);
            else cfg.roles.put(key, cur);
            Collab.saveConfig(this, cfg);
            d[0].dismiss();
            render();
        });
        c.addView(save, sp);

        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    private void pickEffortForRole(final Collab.RoleSpec cur, String[][] effs, final Runnable onPicked) {
        LinearLayout c = column(this);
        c.addView(title(this, getString(R.string.chat_effort), 18));
        final Dialog[] d = new Dialog[1];
        for (final String[] e : effs) {
            boolean on = e[0].equals(cur.effort);
            LinearLayout r = row(this);
            r.setPaddingRelative(dp(this, 4), dp(this, 10), dp(this, 4), dp(this, 10));
            r.setBackgroundResource(ripple(this, false));
            r.addView(radio(this, on));
            TextView tv = title(this, e[1], 15);
            tv.setPaddingRelative(dp(this, 14), 0, 0, 0);
            r.addView(tv, weight1());
            r.setOnClickListener(v -> {
                cur.effort = e[0];
                d[0].dismiss();
                if (onPicked != null) onPicked.run();
            });
            c.addView(r, full());
        }
        d[0] = bottomSheet(this, c);
        d[0].show();
    }

    private String roleName(String roleKey) {
        if (Collab.ROLE_HAND.equals(roleKey)) return getString(R.string.collab_role_hand);
        if (Collab.ROLE_REVIEWER.equals(roleKey)) return getString(R.string.collab_role_reviewer);
        if (Collab.ROLE_FAST.equals(roleKey)) return getString(R.string.collab_role_fast);
        return getString(R.string.collab_role_brain);
    }

    private String roleDesc(String roleKey) {
        if (Collab.ROLE_HAND.equals(roleKey)) return getString(R.string.collab_role_hand_desc);
        if (Collab.ROLE_REVIEWER.equals(roleKey)) return getString(R.string.collab_role_reviewer_desc);
        if (Collab.ROLE_FAST.equals(roleKey)) return getString(R.string.collab_role_fast_desc);
        return getString(R.string.collab_role_brain_desc);
    }

    private String tierName(String tierKey) {
        if (Collab.TIER_DEEP.equals(tierKey)) return getString(R.string.collab_tier_deep);
        if (Collab.TIER_STANDARD.equals(tierKey)) return getString(R.string.collab_tier_standard);
        return getString(R.string.collab_tier_fast);
    }

    private String tierDesc(String tierKey) {
        if (Collab.TIER_DEEP.equals(tierKey)) return getString(R.string.collab_tier_deep_desc);
        if (Collab.TIER_STANDARD.equals(tierKey)) return getString(R.string.collab_tier_standard_desc);
        return getString(R.string.collab_tier_fast_desc);
    }

    private String modeExplain(String mode) {
        if (Collab.MODE_ROUNDTABLE.equals(mode)) return getString(R.string.collab_mode_roundtable_desc);
        if (Collab.MODE_AUTO.equals(mode)) return getString(R.string.collab_mode_auto_desc);
        return getString(R.string.collab_mode_brain_hand_desc);
    }
}
