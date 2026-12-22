package net.runelite.client.plugins.runeprogress;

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

/** RuneLite sidebar panel for RuneProgress. All mutators are safe to call from any thread. */
final class RuneProgressPanel extends PluginPanel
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

	private final JLabel accountValue = valueLabel("Not logged in");
	private final JLabel endpointValue = valueLabel("—");
	private final JLabel statusValue = new JLabel("Waiting for RuneLite login");
	private final JLabel lastSyncValue = valueLabel("Never synced");
	private final JLabel lastSyncDetail = smallLabel(" ");
	private final JLabel pendingValue = valueLabel("0");
	private final JLabel bankValue = valueLabel("Not captured");
	private final JLabel equipmentValue = valueLabel("Not captured");
	private final JLabel historyValue = valueLabel("Not imported");
	private final JButton syncButton = new RoundedButton("Sync now", true);
	private final JButton openProfileButton = new RoundedButton("Open profile", false);
	private final JButton openSetupButton = new RoundedButton("Open Sync Setup", false);

	RuneProgressPanel(RuneProgressPlugin plugin)
	{
		super(false);
		setLayout(new BorderLayout());
		setBackground(BG);

		JPanel content = new JPanel();
		content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
		content.setBackground(BG);
		content.setBorder(new EmptyBorder(12, 10, 12, 10));

		JLabel title = new JLabel("RuneProgress");
		title.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 20));
		title.setForeground(ACCENT);
		title.setAlignmentX(Component.LEFT_ALIGNMENT);
		JLabel subtitle = new JLabel("Local OSRS tracker sync");
		subtitle.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
		subtitle.setForeground(MUTED);
		subtitle.setAlignmentX(Component.LEFT_ALIGNMENT);
		content.add(title);
		content.add(Box.createVerticalStrut(1));
		content.add(subtitle);
		content.add(Box.createVerticalStrut(12));

		// Account card
		RoundedCard accountCard = new RoundedCard();
		accountCard.add(sectionLabel("ACCOUNT"));
		accountValue.setAlignmentX(Component.LEFT_ALIGNMENT);
		accountCard.add(Box.createVerticalStrut(3));
		accountCard.add(accountValue);
		endpointValue.setAlignmentX(Component.LEFT_ALIGNMENT);
		endpointValue.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
		endpointValue.setForeground(MUTED);
		accountCard.add(Box.createVerticalStrut(3));
		accountCard.add(endpointValue);
		content.add(accountCard);
		content.add(Box.createVerticalStrut(8));

		// Status card
		RoundedCard statusCard = new RoundedCard();
		statusCard.add(sectionLabel("STATUS"));
		statusValue.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
		statusValue.setForeground(TEXT);
		statusValue.setAlignmentX(Component.LEFT_ALIGNMENT);
		statusCard.add(Box.createVerticalStrut(4));
		statusCard.add(statusValue);
		lastSyncValue.setAlignmentX(Component.LEFT_ALIGNMENT);
		lastSyncDetail.setAlignmentX(Component.LEFT_ALIGNMENT);
		statusCard.add(Box.createVerticalStrut(10));
		statusCard.add(smallLabel("LAST SYNC"));
		statusCard.add(Box.createVerticalStrut(3));
		statusCard.add(lastSyncValue);
		statusCard.add(Box.createVerticalStrut(2));
		statusCard.add(lastSyncDetail);
		content.add(statusCard);
		content.add(Box.createVerticalStrut(8));

		// Tracker card
		RoundedCard trackerCard = new RoundedCard();
		trackerCard.add(sectionLabel("TRACKERS"));
		addRow(trackerCard, "Pending drops", pendingValue);
		addRow(trackerCard, "Bank snapshot", bankValue);
		addRow(trackerCard, "Worn equipment", equipmentValue);
		addRow(trackerCard, "Loot history", historyValue);
		content.add(trackerCard);
		content.add(Box.createVerticalStrut(12));

		syncButton.setAlignmentX(Component.LEFT_ALIGNMENT);
		syncButton.setMaximumSize(new Dimension(Integer.MAX_VALUE, 34));
		syncButton.setToolTipText("Sync everything to your local RuneProgress server now");
		syncButton.addActionListener(e -> plugin.manualSync());
		content.add(syncButton);
		content.add(Box.createVerticalStrut(6));

		openProfileButton.setAlignmentX(Component.LEFT_ALIGNMENT);
		openProfileButton.setMaximumSize(new Dimension(Integer.MAX_VALUE, 32));
		openProfileButton.addActionListener(e -> plugin.openProfile());
		content.add(openProfileButton);
		content.add(Box.createVerticalStrut(5));

		openSetupButton.setAlignmentX(Component.LEFT_ALIGNMENT);
		openSetupButton.setMaximumSize(new Dimension(Integer.MAX_VALUE, 32));
		openSetupButton.addActionListener(e -> plugin.openSetup());
		content.add(openSetupButton);
		content.add(Box.createVerticalStrut(10));

		JLabel footer = new JLabel("<html><div style='width:190px;color:#8a8a8a;font-size:10px'>"
			+ "Auto syncs after login, milestones, loot, bank changes and on a timer. Everything stays on this machine.</div></html>");
		footer.setAlignmentX(Component.LEFT_ALIGNMENT);
		content.add(footer);
		content.add(Box.createVerticalGlue());

		add(content, BorderLayout.NORTH);
		setPreferredSize(new Dimension(225, 520));
		refreshButtonStates(false);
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

	void setEndpoint(String endpoint)
	{
		endpointValue.setText(endpoint == null || endpoint.isEmpty() ? "—" : endpoint);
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
		refreshButtonStates(syncing);
	}

	private void refreshButtonStates(boolean syncing)
	{
		syncButton.setEnabled(!syncing);
		syncButton.setText(syncing ? "Syncing…" : "Sync now");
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
			setMaximumSize(new Dimension(Integer.MAX_VALUE, 320));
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
