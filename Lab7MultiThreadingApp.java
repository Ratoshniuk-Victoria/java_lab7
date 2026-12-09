
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

public class Lab7MultiThreadingApp extends JFrame {

    private static final double SPEED_PX_PER_SEC = 130.0;
    private static final double CIRCLE_RADIUS = 38.0;
    private static final long RANDOM_DIR_INTERVAL_MS = 1200L;
    private static final long FRAME_SLEEP_MS = 16L;

    enum Kind {
        CARGO_TRUCK,
        PASSENGER_CAR
    }

    static class SimObject {
        final Kind kind;
        double x;
        double y;
        final double radius;
        boolean moving;
        double targetX;
        double targetY;
        double angleRad;
        long lastTurnMillis;

        SimObject(Kind kind, double x, double y, double radius, int panelW, int panelH, Random rnd) {
            this.kind = kind;
            this.x = x;
            this.y = y;
            this.radius = radius;
            this.lastTurnMillis = System.currentTimeMillis();

            if (kind == Kind.CARGO_TRUCK) {
                boolean alreadyInZone = (x >= 0.0 && x <= panelW / 2.0 && y >= 0.0 && y <= panelH / 2.0);
                if (alreadyInZone) {
                    this.moving = false;
                } else {
                    this.moving = true;
                    double minX = Math.min(radius, Math.max(radius, panelW / 2.0 - radius));
                    double maxX = Math.max(minX, panelW / 2.0 - radius);
                    double minY = Math.min(radius, Math.max(radius, panelH / 2.0 - radius));
                    double maxY = Math.max(minY, panelH / 2.0 - radius);
                    this.targetX = minX + rnd.nextDouble() * (maxX - minX);
                    this.targetY = minY + rnd.nextDouble() * (maxY - minY);
                }
            } else {
                boolean alreadyInZone = (x >= panelW / 2.0 && x <= panelW && y >= panelH / 2.0 && y <= panelH);
                if (alreadyInZone) {
                    this.moving = false;
                } else {
                    this.moving = true;
                    double minX = Math.min(panelW / 2.0 + radius, Math.max(panelW / 2.0 + radius, panelW - radius));
                    double maxX = Math.max(minX, panelW - radius);
                    double minY = Math.min(panelH / 2.0 + radius, Math.max(panelH / 2.0 + radius, panelH - radius));
                    double maxY = Math.max(minY, panelH - radius);
                    this.targetX = minX + rnd.nextDouble() * (maxX - minX);
                    this.targetY = minY + rnd.nextDouble() * (maxY - minY);
                }
            }
            this.angleRad = rnd.nextDouble() * Math.PI * 2.0;
        }
    }

    static class SharedSimulationState {
        final Object lock = new Object();
        final List<SimObject> objects = Collections.synchronizedList(new ArrayList<>());

        void addObject(SimObject obj) {
            synchronized (lock) {
                objects.add(obj);
            }
        }

        List<SimObject> snapshot() {
            synchronized (lock) {
                return new ArrayList<>(objects);
            }
        }
    }

    abstract static class BaseAI extends Thread {
        protected final SharedSimulationState state;
        protected final JPanel canvas;
        protected volatile boolean running = true;
        protected volatile boolean paused = false;
        protected final Object pauseLock = new Object();

        protected BaseAI(String name, SharedSimulationState state, JPanel canvas) {
            super(name);
            this.state = state;
            this.canvas = canvas;
        }

        public void pauseWorker() {
            paused = true;
        }

        public void resumeWorker() {
            synchronized (pauseLock) {
                paused = false;
                pauseLock.notifyAll();
            }
        }

        public void stopWorker() {
            running = false;
            resumeWorker();
            interrupt();
        }

        protected void awaitIfPaused() throws InterruptedException {
            synchronized (pauseLock) {
                while (paused && running) {
                    pauseLock.wait();
                }
            }
        }

        protected abstract void stepSimulation(double dtSeconds, int w, int h);

        @Override
        public void run() {
            long prevTime = System.nanoTime();
            while (running) {
                try {
                    awaitIfPaused();
                    if (!running) {
                        break;
                    }
                    long now = System.nanoTime();
                    double dt = Math.min(0.05, (now - prevTime) / 1_000_000_000.0);
                    prevTime = now;

                    int w = Math.max(120, canvas.getWidth());
                    int h = Math.max(120, canvas.getHeight());

                    stepSimulation(dt, w, h);
                    canvas.repaint();

                    Thread.sleep(FRAME_SLEEP_MS);
                } catch (InterruptedException ex) {
                    if (!running) {
                        break;
                    }
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    static class CargoTruckAI extends BaseAI {
        CargoTruckAI(SharedSimulationState state, JPanel canvas) {
            super("CargoTruckAI-Thread", state, canvas);
        }

        @Override
        protected void stepSimulation(double dtSeconds, int w, int h) {
            synchronized (state.lock) {
                for (SimObject obj : state.objects) {
                    if (obj.kind != Kind.CARGO_TRUCK || !obj.moving) {
                        continue;
                    }
                    double dx = obj.targetX - obj.x;
                    double dy = obj.targetY - obj.y;
                    double dist = Math.hypot(dx, dy);
                    double step = SPEED_PX_PER_SEC * dtSeconds;

                    if (dist <= step || dist < 1.0) {
                        obj.x = obj.targetX;
                        obj.y = obj.targetY;
                        obj.moving = false;
                    } else {
                        obj.x += (dx / dist) * step;
                        obj.y += (dy / dist) * step;
                    }
                }
            }
        }
    }

    static class PassengerCarAI extends BaseAI {
        PassengerCarAI(SharedSimulationState state, JPanel canvas) {
            super("PassengerCarAI-Thread", state, canvas);
        }

        @Override
        protected void stepSimulation(double dtSeconds, int w, int h) {
            synchronized (state.lock) {
                for (SimObject obj : state.objects) {
                    if (obj.kind != Kind.PASSENGER_CAR || !obj.moving) {
                        continue;
                    }
                    double dx = obj.targetX - obj.x;
                    double dy = obj.targetY - obj.y;
                    double dist = Math.hypot(dx, dy);
                    double step = SPEED_PX_PER_SEC * dtSeconds;

                    if (dist <= step || dist < 1.0) {
                        obj.x = obj.targetX;
                        obj.y = obj.targetY;
                        obj.moving = false;
                    } else {
                        obj.x += (dx / dist) * step;
                        obj.y += (dy / dist) * step;
                    }
                }
            }
        }
    }

    static class SimulationCanvas extends JPanel {
        private final SharedSimulationState state;

        SimulationCanvas(SharedSimulationState state) {
            this.state = state;
            setBackground(new Color(248, 250, 252));
            setDoubleBuffered(true);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int w = getWidth();
            int h = getHeight();

            g2.setColor(new Color(219, 234, 254));
            g2.fillRect(0, 0, w / 2, h / 2);
            g2.setColor(new Color(30, 64, 175));
            g2.drawRect(0, 0, w / 2, h / 2);
            g2.setFont(new Font("SansSerif", Font.BOLD, 12));
            g2.drawString("Цільова зона вантажних авто [0, 0] (w/2 x h/2)", 10, 20);

            g2.setColor(new Color(220, 252, 231));
            g2.fillRect(w / 2, h / 2, w - w / 2, h - h / 2);
            g2.setColor(new Color(22, 101, 52));
            g2.drawRect(w / 2, h / 2, w - w / 2, h - h / 2);
            g2.drawString("Цільова зона легкових авто [w/2, h/2] (w/2 x h/2)", w / 2 + 10, h / 2 + 20);

            List<SimObject> snapshot = state.snapshot();
            for (SimObject obj : snapshot) {
                int r = (int) Math.round(obj.radius);
                int cx = (int) Math.round(obj.x);
                int cy = (int) Math.round(obj.y);

                if (obj.kind == Kind.CARGO_TRUCK) {
                    if (obj.moving) {
                        g2.setColor(new Color(37, 99, 235, 90));
                        g2.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f, new float[]{4f, 4f}, 0f));
                        g2.drawLine(cx, cy, (int) Math.round(obj.targetX), (int) Math.round(obj.targetY));
                    }
                    g2.setColor(new Color(37, 99, 235));
                    g2.setStroke(new BasicStroke(2f));
                    g2.fillRoundRect(cx - r, cy - r, r * 2, r * 2, 10, 10);
                    g2.setColor(Color.WHITE);
                    g2.setFont(new Font("SansSerif", Font.BOLD, 11));
                    g2.drawString("Вантаж", cx - 22, cy + 4);
                } else {
                    if (obj.moving) {
                        g2.setColor(new Color(22, 163, 74, 90));
                        g2.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f, new float[]{4f, 4f}, 0f));
                        g2.drawLine(cx, cy, (int) Math.round(obj.targetX), (int) Math.round(obj.targetY));
                    }
                    g2.setColor(new Color(22, 163, 74));
                    g2.setStroke(new BasicStroke(2f));
                    g2.fillOval(cx - r, cy - r, r * 2, r * 2);
                    g2.setColor(Color.WHITE);
                    g2.setFont(new Font("SansSerif", Font.BOLD, 11));
                    g2.drawString("Легк", cx - 15, cy + 4);
                }
            }
            g2.dispose();
        }
    }

    private final SharedSimulationState simState = new SharedSimulationState();
    private final SimulationCanvas canvas = new SimulationCanvas(simState);
    private final Random random = new Random();

    private final CargoTruckAI truckThread;
    private final PassengerCarAI carThread;

    private final JButton truckPauseBtn = new JButton("Пауза (Вантажні)");
    private final JButton truckResumeBtn = new JButton("Продовжити (Вантажні)");
    private final JComboBox<String> truckPriorityBox = new JComboBox<>(
            new String[]{"MIN_PRIORITY (1)", "NORM_PRIORITY (5)", "MAX_PRIORITY (10)"}
    );

    private final JButton carPauseBtn = new JButton("Пауза (Легкові)");
    private final JButton carResumeBtn = new JButton("Продовжити (Легкові)");
    private final JComboBox<String> carPriorityBox = new JComboBox<>(
            new String[]{"MIN_PRIORITY (1)", "NORM_PRIORITY (5)", "MAX_PRIORITY (10)"}
    );

    private final JButton addTruckBtn = new JButton("+ Вантажне авто");
    private final JButton addCarBtn = new JButton("+ Легкове авто");

    public Lab7MultiThreadingApp() {
        super("ЛР №7: Багатопотокове моделювання руху (Варіант 15 — Завд. 1 та 2)");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setLayout(new BorderLayout(8, 8));

        truckPriorityBox.setSelectedIndex(1);
        carPriorityBox.setSelectedIndex(1);

        truckThread = new CargoTruckAI(simState, canvas);
        carThread = new PassengerCarAI(simState, canvas);

        JPanel topControls = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
        topControls.setBorder(BorderFactory.createTitledBorder("Керування потоками Вантажних автомобілів (Завд. 1.1)"));
        topControls.add(addTruckBtn);
        topControls.add(truckPauseBtn);
        topControls.add(truckResumeBtn);
        topControls.add(new JLabel("Пріоритет:"));
        topControls.add(truckPriorityBox);

        JPanel bottomControls = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
        bottomControls.setBorder(BorderFactory.createTitledBorder("Керування потоками Легкових автомобілів (Завд. 1.2)"));
        bottomControls.add(addCarBtn);
        bottomControls.add(carPauseBtn);
        bottomControls.add(carResumeBtn);
        bottomControls.add(new JLabel("Пріоритет:"));
        bottomControls.add(carPriorityBox);

        JPanel northWrapper = new JPanel(new BorderLayout());
        northWrapper.add(topControls, BorderLayout.NORTH);
        northWrapper.add(bottomControls, BorderLayout.SOUTH);

        add(northWrapper, BorderLayout.NORTH);
        canvas.setPreferredSize(new Dimension(820, 480));
        add(canvas, BorderLayout.CENTER);

        seedInitialObjects();

        addTruckBtn.addActionListener(e -> spawnObject(Kind.CARGO_TRUCK));
        addCarBtn.addActionListener(e -> spawnObject(Kind.PASSENGER_CAR));

        truckPauseBtn.addActionListener(e -> truckThread.pauseWorker());
        truckResumeBtn.addActionListener(e -> truckThread.resumeWorker());
        truckPriorityBox.addActionListener(e -> truckThread.setPriority(selectedPriority(truckPriorityBox)));

        carPauseBtn.addActionListener(e -> carThread.pauseWorker());
        carResumeBtn.addActionListener(e -> carThread.resumeWorker());
        carPriorityBox.addActionListener(e -> carThread.setPriority(selectedPriority(carPriorityBox)));

        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                truckThread.stopWorker();
                carThread.stopWorker();
            }
        });

        pack();
        setLocationRelativeTo(null);

        truckThread.start();
        carThread.start();
    }

    private int selectedPriority(JComboBox<String> box) {
        int idx = box.getSelectedIndex();
        if (idx == 0) return Thread.MIN_PRIORITY;
        if (idx == 2) return Thread.MAX_PRIORITY;
        return Thread.NORM_PRIORITY;
    }

    private void seedInitialObjects() {
        int w = canvas.getPreferredSize().width;
        int h = canvas.getPreferredSize().height;

        simState.addObject(new SimObject(Kind.CARGO_TRUCK, w * 0.78, h * 0.25, 24.0, w, h, random));
        simState.addObject(new SimObject(Kind.CARGO_TRUCK, w * 0.65, h * 0.75, 24.0, w, h, random));
        simState.addObject(new SimObject(Kind.CARGO_TRUCK, w * 0.20, h * 0.20, 24.0, w, h, random));

        simState.addObject(new SimObject(Kind.PASSENGER_CAR, w * 0.22, h * 0.30, 22.0, w, h, random));
        simState.addObject(new SimObject(Kind.PASSENGER_CAR, w * 0.35, h * 0.70, 22.0, w, h, random));
        simState.addObject(new SimObject(Kind.PASSENGER_CAR, w * 0.75, h * 0.75, 22.0, w, h, random));
    }

    private void spawnObject(Kind kind) {
        int w = Math.max(200, canvas.getWidth());
        int h = Math.max(200, canvas.getHeight());
        double r = (kind == Kind.CARGO_TRUCK) ? 24.0 : 22.0;
        double x = r + random.nextDouble() * Math.max(10.0, w - 2 * r);
        double y = r + random.nextDouble() * Math.max(10.0, h - 2 * r);
        simState.addObject(new SimObject(kind, x, y, r, w, h, random));
        canvas.repaint();
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new Lab7MultiThreadingApp().setVisible(true));
    }
}
