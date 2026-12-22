package net.runelite.client.plugins.runesync;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.border.EmptyBorder;
import net.runelite.client.ui.PluginPanel;

/** RuneLite sidebar panel for RuneSync: site controls, sync status and tracker state. */
final class RuneSyncPanel extends PluginPanel
{
	private static final Color BG = new Color(0x1E1E1E);
	private static final Color CARD = new Color(0x2B2B2B);
	private static final Color CARD_BORDER = new Color(0x3C3C3C);
	private static final Color ACCENT = new Color(0xFF981F);
	private static final Color TEXT = new Color(0xE8E8E8);
	private static final Color MUTED = new Color(0xA0A0A0);
	private static final Color GREEN = new Color(0x4ADE80);
	private static final Color YELLOW = new Color(0xFACC15);
	private static final Color RED = new Color(0xF87171);

	private final JLabel siteStatusValue = valueLabel("Starting…");
	private final JLabel siteUrlValue = new JLabel("http://127.0.0.1:8765");
	private final JLabel profilesValue = smallLabel(" ");
	private final JLabel accountValue = valueLabel("Not logged in");
	private final JLabel statusValue = new JLabel("Waiting for RuneLite login");
	private final JLabel lastSyncValue = valueLabel("Never synced");
	private final JLabel lastSyncDetail = smallLabel(" ");
	private final JLabel pendingValue = valueLabel("0");
	private final JLabel bankValue = valueLabel("Not captured");
	private final JLabel equipmentValue = valueLabel("Not captured");
	private final JLabel historyValue = valueLabel("Not imported");
	private final JButton openSiteButton = new RoundedButton("Open RuneSync website", true);
	private final JButton openSetupButton = new RoundedButton("Open Sync Setup", false);
	private final JButton openProfileButton = new RoundedButton("Open my profile", false);
	private final JButton serverButton = new RoundedButton("Stop server", false);
	private final JButton syncButton = new RoundedButton("Sync now", false);
	private boolean serverRunning = false;
	private boolean serverBusy = true;
	private boolean syncing = false;

	RuneSyncPanel(RuneSyncPlugin plugin)
	{
		// Standard scrollable PluginPanel wrapper: RuneLite adds getWrappedPanel() to the sidebar,
		// whose preferred size is 242 x 0, so this panel's content height can never inflate the
		// sidebar (and therefore the game canvas) beyond the window.
		super();
		setLayout(new BorderLayout());
		setBackground(BG);

		JPanel content = new JPanel();
		content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
		content.setBackground(BG);
		content.setBorder(new EmptyBorder(12, 10, 12, 10));

		JLabel title = new JLabel("RuneSync");
		title.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 20));
		title.setForeground(ACCENT);
		title.setAlignmentX(Component.LEFT_ALIGNMENT);
		JLabel subtitle = new JLabel("Built-in OSRS progress tracker");
		subtitle.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
		subtitle.setForeground(MUTED);
		subtitle.setAlignmentX(Component.LEFT_ALIGNMENT);
		content.add(title);
		content.add(Box.createVerticalStrut(1));
		content.add(subtitle);
		content.add(Box.createVerticalStrut(12));

		// Website / server card
		RoundedCard siteCard = new RoundedCard();
		siteCard.add(sectionLabel("WEBSITE"));
		siteStatusValue.setAlignmentX(Component.LEFT_ALIGNMENT);
		siteCard.add(Box.createVerticalStrut(4));
		siteCard.add(siteStatusValue);
		siteUrlValue.setAlignmentX(Component.LEFT_ALIGNMENT);
		siteUrlValue.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
		siteUrlValue.setForeground(MUTED);
		siteCard.add(Box.createVerticalStrut(3));
		siteCard.add(siteUrlValue);
		profilesValue.setAlignmentX(Component.LEFT_ALIGNMENT);
		siteCard.add(Box.createVerticalStrut(3));
		siteCard.add(profilesValue);
		siteCard.add(Box.createVerticalStrut(10));

		openSiteButton.setAlignmentX(Component.LEFT_ALIGNMENT);
		openSiteButton.setMaximumSize(new Dimension(Integer.MAX_VALUE, 34));
		openSiteButton.setToolTipText("Open the RuneSync website in your browser");
		openSiteButton.addActionListener(e -> plugin.openSite());
		siteCard.add(openSiteButton);
		siteCard.add(Box.createVerticalStrut(6));

		openSetupButton.setAlignmentX(Component.LEFT_ALIGNMENT);
		openSetupButton.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
		openSetupButton.addActionListener(e -> plugin.openSetup());
		siteCard.add(openSetupButton);
		siteCard.add(Box.createVerticalStrut(5));

		openProfileButton.setAlignmentX(Component.LEFT_ALIGNMENT);
		openProfileButton.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
		openProfileButton.addActionListener(e -> plugin.openProfile());
		siteCard.add(openProfileButton);
		siteCard.add(Box.createVerticalStrut(6));

		serverButton.setAlignmentX(Component.LEFT_ALIGNMENT);
		serverButton.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
		serverButton.setToolTipText("Stop the embedded RuneSync website/server to free its memory and port; RuneLite keeps running");
		serverButton.addActionListener(e ->
		{
			if (plugin != null)
			{
				plugin.toggleServer();
			}
		});
		siteCard.add(serverButton);
		content.add(siteCard);
		content.add(Box.createVerticalStrut(8));

		// Account card
		RoundedCard accountCard = new RoundedCard();
		accountCard.add(sectionLabel("ACCOUNT"));
		accountValue.setAlignmentX(Component.LEFT_ALIGNMENT);
		accountCard.add(Box.createVerticalStrut(3));
		accountCard.add(accountValue);
		statusValue.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
		statusValue.setForeground(TEXT);
		statusValue.setAlignmentX(Component.LEFT_ALIGNMENT);
		accountCard.add(Box.createVerticalStrut(4));
		accountCard.add(statusValue);
		content.add(accountCard);
		content.add(Box.createVerticalStrut(8));

		// Sync card
		RoundedCard syncCard = new RoundedCard();
		syncCard.add(sectionLabel("LAST SYNC"));
		lastSyncValue.setAlignmentX(Component.LEFT_ALIGNMENT);
		lastSyncDetail.setAlignmentX(Component.LEFT_ALIGNMENT);
		syncCard.add(Box.createVerticalStrut(3));
		syncCard.add(lastSyncValue);
		syncCard.add(Box.createVerticalStrut(2));
		syncCard.add(lastSyncDetail);
		syncCard.add(Box.createVerticalStrut(10));

		syncButton.setAlignmentX(Component.LEFT_ALIGNMENT);
		syncButton.setMaximumSize(new Dimension(Integer.MAX_VALUE, 34));
		syncButton.setToolTipText("Capture and sync everything into the built-in RuneSync website now");
		syncButton.addActionListener(e -> plugin.manualSync());
		syncCard.add(syncButton);
		content.add(syncCard);
		content.add(Box.createVerticalStrut(8));

		// Tracker card
		RoundedCard trackerCard = new RoundedCard();
		trackerCard.add(sectionLabel("TRACKERS"));
		addRow(trackerCard, "Pending drops", pendingValue);
		addRow(trackerCard, "Bank snapshot", bankValue);
		addRow(trackerCard, "Worn equipment", equipmentValue);
		addRow(trackerCard, "Loot history", historyValue);
		content.add(trackerCard);
		content.add(Box.createVerticalStrut(10));

		JLabel footer = new JLabel("<html><div style='width:190px;color:#8a8a8a;font-size:10px'>"
			+ "Everything runs inside RuneLite and is stored on this machine. Auto syncs after login, milestones, loot, bank changes and on a timer.</div></html>");
		footer.setAlignmentX(Component.LEFT_ALIGNMENT);
		content.add(footer);
		content.add(Box.createVerticalGlue());

		add(content, BorderLayout.NORTH);
		refreshButtonStates();
	}

	private static JLabel sectionLabel(String text)
	{
		JLabel label = new JLabel(text);
		label.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 10));
		label.setForeground(ACCENT);
		label.setAlignmentX(Component.LEFT_ALIGNMENT);
		return label;
	}

	private static JLabel smallLabel(String text)
	{
		JLabel label = new JLabel(text);
		label.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 10));
		label.setForeground(MUTED);
		label.setAlignmentX(Component.LEFT_ALIGNMENT);
		return label;
	}

	private static JLabel valueLabel(String text)
	{
		JLabel label = new JLabel(text);
		label.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
		label.setForeground(TEXT);
		label.setAlignmentX(Component.LEFT_ALIGNMENT);
		return label;
	}

	private static void addRow(JPanel parent, String name, JLabel value)
	{
		JPanel row = new JPanel(new BorderLayout(8, 0));
		row.setOpaque(false);
		row.setAlignmentX(Component.LEFT_ALIGNMENT);
		row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 22));
		JLabel nameLabel = new JLabel(name);
		nameLabel.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
		nameLabel.setForeground(MUTED);
		value.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
		value.setHorizontalAlignment(SwingConstants.RIGHT);
		row.add(nameLabel, BorderLayout.WEST);
		row.add(value, BorderLayout.EAST);
		row.setBorder(new EmptyBorder(3, 0, 3, 0));
		parent.add(row);
	}

	void setSiteUrl(String url)
	{
		siteUrlValue.setText(url == null || url.isEmpty() ? "—" : url);
	}

	void setSiteStatus(String text, int tone)
	{
		siteStatusValue.setText(text);
		siteStatusValue.setForeground(tone == 1 ? GREEN : tone == 2 ? YELLOW : tone == 3 ? RED : TEXT);
	}

	void setProfiles(String text)
	{
		String safe = text == null || text.isEmpty() ? " " : text;
		profilesValue.setText(safe.length() > 46 ? safe.substring(0, 43) + "…" : safe);
		profilesValue.setToolTipText(safe);
	}

	void setAccount(String username)
	{
		accountValue.setText(username == null || username.isEmpty() ? "Not logged in" : username);
	}

	void setStatus(String text, int tone)
	{
		statusValue.setText(text);
		statusValue.setForeground(tone == 1 ? GREEN : tone == 2 ? YELLOW : tone == 3 ? RED : TEXT);
	}

	void setLastSync(String title, String detail)
	{
		lastSyncValue.setText(title);
		String safe = detail == null || detail.isEmpty() ? " " : detail;
		String compact = safe.length() > 44 ? safe.substring(0, 41) + "…" : safe;
		lastSyncDetail.setText(compact);
		lastSyncDetail.setToolTipText(safe);
	}

	void setPending(int count)
	{
		pendingValue.setText(String.valueOf(count));
		pendingValue.setForeground(count > 0 ? ACCENT : TEXT);
	}

	void setBankStatus(String text)
	{
		bankValue.setText(text);
	}

	void setEquipmentStatus(String text)
	{
		equipmentValue.setText(text);
	}

	void setHistoryStatus(String text)
	{
		historyValue.setText(text);
	}

	void setSyncing(boolean syncing)
	{
		this.syncing = syncing;
		refreshButtonStates();
	}

	void setServerRunning(boolean running, boolean busy)
	{
		this.serverRunning = running;
		this.serverBusy = busy;
		refreshButtonStates();
	}

	private void refreshButtonStates()
	{
		openSiteButton.setEnabled(serverRunning);
		openSetupButton.setEnabled(serverRunning);
		openProfileButton.setEnabled(serverRunning);
		syncButton.setEnabled(serverRunning && !syncing);
		syncButton.setText(syncing ? "Syncing…" : "Sync now");
		serverButton.setEnabled(!serverBusy);
		serverButton.setText(serverBusy ? "Please wait…" : serverRunning ? "Stop server" : "Start server");
		serverButton.setToolTipText(serverRunning
			? "Stop the embedded RuneSync website/server to free its memory and port; RuneLite keeps running"
			: "Start the embedded RuneSync website/server again");
	}

	// Visible for the panel rendering test.
	String serverButtonLabel()
	{
		return serverButton.getText();
	}

	boolean serverButtonEnabled()
	{
		return serverButton.isEnabled();
	}

	// ------------------------------------------------------------------ custom UI bits
	private static final class RoundedCard extends JPanel
	{
		RoundedCard()
		{
			setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
			setOpaque(false);
			setBorder(new EmptyBorder(11, 12, 12, 12));
			setAlignmentX(Component.LEFT_ALIGNMENT);
			setMaximumSize(new Dimension(Integer.MAX_VALUE, 420));
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			Graphics2D g2 = (Graphics2D) g.create();
			try
			{
				g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				g2.setColor(CARD);
				g2.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
				g2.setColor(CARD_BORDER);
				g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 10, 10);
			}
			finally
			{
				g2.dispose();
			}
			super.paintComponent(g);
		}
	}

	private static final class RoundedButton extends JButton
	{
		private final boolean primary;

		RoundedButton(String text, boolean primary)
		{
			super(text);
			this.primary = primary;
			setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
			setForeground(primary ? new Color(0x1B1206) : TEXT);
			setFocusPainted(false);
			setBorderPainted(false);
			setContentAreaFilled(false);
			setOpaque(false);
			setCursor(new Cursor(Cursor.HAND_CURSOR));
			setPreferredSize(new Dimension(180, 34));
			addMouseListener(new MouseAdapter()
			{
				@Override
				public void mouseEntered(MouseEvent e)
				{
					if (isEnabled())
					{
						repaint();
					}
				}

				@Override
				public void mouseExited(MouseEvent e)
				{
					repaint();
				}
			});
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			Graphics2D g2 = (Graphics2D) g.create();
			try
			{
				g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				boolean hover = getModel().isRollover() && isEnabled();
				Color fill;
				if (primary)
				{
					fill = !isEnabled() ? new Color(0x7A4E1F) : hover ? new Color(0xFFB04A) : ACCENT;
				}
				else
				{
					fill = hover ? new Color(0x3A3A3A) : new Color(0x323232);
				}
				g2.setColor(fill);
				g2.fillRoundRect(0, 0, getWidth(), getHeight(), 8, 8);
				if (!primary)
				{
					g2.setColor(CARD_BORDER);
					g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 8, 8);
				}
			}
			finally
			{
				g2.dispose();
			}
			super.paintComponent(g);
		}
	}
}
