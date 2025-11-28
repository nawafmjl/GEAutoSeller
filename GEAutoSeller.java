import org.dreambot.api.script.AbstractScript;
import org.dreambot.api.script.Category;
import org.dreambot.api.script.ScriptManifest;
import org.dreambot.api.methods.container.impl.bank.Bank;
import org.dreambot.api.methods.container.impl.bank.BankMode;
import org.dreambot.api.methods.grandexchange.GrandExchange;
import org.dreambot.api.methods.container.impl.Inventory;
import org.dreambot.api.methods.widget.Widgets;
import org.dreambot.api.input.Mouse;
import org.dreambot.api.methods.input.Camera;
import org.dreambot.api.wrappers.widgets.WidgetChild;
import org.dreambot.api.wrappers.items.Item;
import org.dreambot.api.utilities.Sleep;
import org.dreambot.api.methods.interactive.NPCs;
import org.dreambot.api.wrappers.interactive.NPC;
import org.dreambot.api.Client;

import javax.swing.*;
import javax.swing.table.*;
import java.awt.*;
import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.List;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

@ScriptManifest(
        name = "GE Auto Seller",
        description = "Select items from bank and sell them on GE automatically",
        author = "Nawafmjl",
        version = 1.0,
        category = Category.MONEYMAKING
)
public class GEAutoSeller extends AbstractScript {

    private enum Phase {
        LOADING_PRICES,
        ITEM_SELECTION,
        DEPOSIT_INVENTORY,
        WITHDRAWING,
        SELLING,
        WAITING_FOR_SALES,
        COLLECTING,
        FINISHED
    }

    private Phase currentPhase = Phase.LOADING_PRICES;

    private List<BankItemInfo> allBankItems = new ArrayList<>();
    private List<BankItemInfo> filteredItems = new ArrayList<>();
    private Set<Integer> selectedItemIds = new HashSet<>();

    private Map<Integer, Integer> priceCache = new HashMap<>();
    private boolean pricesLoaded = false;

    private List<BankItemInfo> itemsToSell = new ArrayList<>();
    private List<BankItemInfo> itemsSkippedPrice = new ArrayList<>();
    private List<BankItemInfo> itemsToRetry = new ArrayList<>();
    private List<BankItemInfo> itemsFailedFinal = new ArrayList<>();
    private Set<Integer> retriedItemIds = new HashSet<>();
    private int currentWithdrawIndex = 0;
    private int offersCreated = 0;
    private boolean isRetryRound = false;

    private int discountClicks = 1;

    private boolean bankDataLoaded = false;

    private long collectWaitStartTime = 0;
    private long saleWaitStartTime = 0;
    private static final long COLLECT_WAIT_TIMEOUT = 45000;
    private static final long SALE_WAIT_TIMEOUT = 12000;

    private int totalItemsSelected = 0;
    private int totalItemsSkippedPrice = 0;
    private int totalItemsFailedToSell = 0;
    private int totalOffersCreated = 0;
    private int totalItemsSold = 0;
    private int totalItemsUnsold = 0;
    private long startTime = 0;
    private int itemsProcessedThisSession = 0;

    // GP tracking for paint
    private long totalGPMade = 0;
    private boolean scriptRunning = false;

    // Error recovery
    private int geOpenFailCount = 0;
    private static final int MAX_GE_OPEN_FAILS = 5;

    // Price protection - two-way
    private int undersellingProtectionPercent = 15; // Skip if GE price is 15%+ BELOW estimate
    private int oversellingProtectionPercent = 50;  // Skip if GE price is 50%+ ABOVE estimate
    private boolean undersellingProtectionEnabled = true;
    private boolean oversellingProtectionEnabled = true;

    private SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss");
    private Random random = new Random();

    private int actionsSinceBreak = 0;
    private int itemsSoldSinceBreak = 0;

    private JFrame mainFrame;
    private JTable itemTable;
    private DefaultTableModel tableModel;
    private JTextField searchField;
    private JTextField minPriceField;
    private JTextField maxPriceField;
    private JButton searchBtn;
    private JButton filterByUnitBtn;
    private JButton filterByTotalBtn;
    private JButton selectAllBtn;
    private JButton deselectAllBtn;
    private JButton startBtn;
    private JButton refreshBtn;
    private JLabel statusLabel;
    private JLabel selectedLabel;
    private JLabel bankStatusLabel;
    private JLabel statsLabel;
    private JTextArea logArea;
    private JComboBox<String> discountComboBox;

    // Two-way protection UI components
    private JToggleButton undersellingToggle;
    private JToggleButton oversellingToggle;
    private JTextField undersellingPercentField;
    private JTextField oversellingPercentField;
    private JLabel undersellingStatusLabel;
    private JLabel oversellingStatusLabel;

    private Set<Integer> untradeableIds = new HashSet<>(Arrays.asList(
            6529, 6570, 21295, 12954, 8850, 13343, 22109, 21898, 995  // 6529 = Tokkul
    ));

    // ==================== BEZIER MOUSE SYSTEM v2 ====================
    // Features: Session personality, fatigue modeling, speed variation, behavioral randomness

    // Session personality - randomized at start, changes how mouse behaves
    private double personalitySpeed = 1.0;
    private double personalityCurviness = 1.0;
    private double personalityPrecision = 1.0;
    private int personalityDirectChance = 12;
    private boolean personalityInitialized = false;

    // Fatigue system
    private long sessionStartTime = System.currentTimeMillis();
    private int movesSinceRest = 0;

    private void initializePersonality() {
        if (personalityInitialized) return;

        int style = random.nextInt(100);

        if (style < 20) {
            personalitySpeed = 1.2 + random.nextDouble() * 0.3;
            personalityCurviness = 0.4 + random.nextDouble() * 0.3;
            personalityPrecision = 0.8 + random.nextDouble() * 0.2;
            personalityDirectChance = 20 + random.nextInt(15);
            logActivity("Mouse style: Rusher");
        } else if (style < 40) {
            personalitySpeed = 0.7 + random.nextDouble() * 0.2;
            personalityCurviness = 1.2 + random.nextDouble() * 0.4;
            personalityPrecision = 1.1 + random.nextDouble() * 0.2;
            personalityDirectChance = 5 + random.nextInt(5);
            logActivity("Mouse style: Careful");
        } else if (style < 60) {
            personalitySpeed = 0.9 + random.nextDouble() * 0.3;
            personalityCurviness = 0.8 + random.nextDouble() * 0.4;
            personalityPrecision = 0.6 + random.nextDouble() * 0.2;
            personalityDirectChance = 10 + random.nextInt(10);
            logActivity("Mouse style: Casual");
        } else {
            personalitySpeed = 0.9 + random.nextDouble() * 0.2;
            personalityCurviness = 0.9 + random.nextDouble() * 0.2;
            personalityPrecision = 0.9 + random.nextDouble() * 0.2;
            personalityDirectChance = 10 + random.nextInt(8);
            logActivity("Mouse style: Normal");
        }

        personalityInitialized = true;
    }

    private double getFatigueFactor() {
        long minutesPlaying = (System.currentTimeMillis() - sessionStartTime) / 60000;
        double fatigue = 1.0 + (minutesPlaying * 0.01) + (movesSinceRest * 0.002);
        return Math.min(fatigue, 1.5);
    }

    private void resetFatigue() {
        movesSinceRest = 0;
    }

    private void bezierMouseMove(Point target) {
        initializePersonality();
        movesSinceRest++;

        Point start = Mouse.getPosition();
        if (start == null) {
            Mouse.move(target);
            return;
        }

        int startX = start.x;
        int startY = start.y;
        int endX = target.x;
        int endY = target.y;

        double distance = Math.sqrt(Math.pow(endX - startX, 2) + Math.pow(endY - startY, 2));

        if (distance < 10) {
            Mouse.move(target);
            return;
        }

        int directChance = personalityDirectChance;
        if (distance < 80) directChance += 15;
        if (random.nextInt(100) < directChance) {
            Mouse.move(target);
            return;
        }

        Point[] controlPoints = generateControlPoints(startX, startY, endX, endY, distance);
        int steps = calculateSteps(distance);

        boolean isRushing = random.nextInt(100) < 30;
        boolean isDistracted = random.nextInt(100) < 5;

        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            Point nextPoint = calculateBezierPoint(t, controlPoints);

            double fatigue = getFatigueFactor();
            if (random.nextInt(100) < (int)(12 * fatigue / personalityPrecision)) {
                int jitter = (int)(2 * fatigue);
                nextPoint.x += random.nextInt(jitter * 2 + 1) - jitter;
                nextPoint.y += random.nextInt(jitter * 2 + 1) - jitter;
            }

            Mouse.move(nextPoint);

            int sleepTime = calculateMoveSleep(t, distance, isRushing);
            if (sleepTime > 0) {
                Sleep.sleep(sleepTime);
            }

            if (isDistracted && i == steps / 2) {
                Sleep.sleep(50 + random.nextInt(150));
                isDistracted = false;
            }
        }

        int precisionRoll = random.nextInt(100);
        if (precisionRoll < (int)(85 * personalityPrecision)) {
            Mouse.move(target);
        } else if (precisionRoll < 95) {
            int missX = target.x + random.nextInt(5) - 2;
            int missY = target.y + random.nextInt(5) - 2;
            Mouse.move(new Point(missX, missY));
            if (random.nextInt(100) < 70) {
                Sleep.sleep(20 + random.nextInt(40));
                Mouse.move(target);
            }
        }
    }

    private Point[] generateControlPoints(int startX, int startY, int endX, int endY, double distance) {
        List<Point> points = new ArrayList<>();
        points.add(new Point(startX, startY));

        int numControlPoints;
        if (distance < 80) {
            numControlPoints = random.nextInt(100) < 70 ? 1 : 0;
        } else if (distance < 200) {
            numControlPoints = 1;
        } else if (distance < 400) {
            numControlPoints = random.nextInt(100) < 70 ? 1 : 2;
        } else {
            numControlPoints = random.nextInt(100) < 50 ? 2 : 1;
        }

        if (random.nextInt(100) < 8) {
            numControlPoints = 0;
        }

        for (int i = 0; i < numControlPoints; i++) {
            double progress = (double)(i + 1) / (numControlPoints + 1);
            progress += (random.nextDouble() - 0.5) * 0.3;
            progress = Math.max(0.2, Math.min(0.8, progress));

            int baseX = (int)(startX + (endX - startX) * progress);
            int baseY = (int)(startY + (endY - startY) * progress);

            double deviation = distance * getDeviationFactor() * personalityCurviness;
            deviation *= getFatigueFactor();

            double angle = Math.atan2(endY - startY, endX - startX) + Math.PI / 2;

            if (random.nextBoolean()) {
                deviation = -deviation;
            }

            int controlX = (int)(baseX + Math.cos(angle) * deviation);
            int controlY = (int)(baseY + Math.sin(angle) * deviation);

            controlX = Math.max(5, Math.min(760, controlX));
            controlY = Math.max(5, Math.min(500, controlY));

            points.add(new Point(controlX, controlY));
        }

        points.add(new Point(endX, endY));
        return points.toArray(new Point[0]);
    }

    private double getDeviationFactor() {
        int roll = random.nextInt(100);
        if (roll < 50) {
            return 0.03 + random.nextDouble() * 0.06;
        } else if (roll < 75) {
            return 0.07 + random.nextDouble() * 0.08;
        } else if (roll < 90) {
            return 0.12 + random.nextDouble() * 0.10;
        } else {
            return 0.18 + random.nextDouble() * 0.12;
        }
    }

    private int calculateSteps(double distance) {
        double pixelsPerStep = 7 + random.nextDouble() * 3;
        pixelsPerStep *= personalitySpeed;

        int baseSteps = (int)(distance / pixelsPerStep);

        int variance = Math.max(1, baseSteps / 5);
        baseSteps += random.nextInt(variance * 2) - variance;

        return Math.max(5, Math.min(45, baseSteps));
    }

    private int calculateMoveSleep(double t, double distance, boolean isRushing) {
        int baseSleep;

        if (isRushing) {
            baseSleep = random.nextInt(100) < 70 ? 0 : 1;
        } else {
            int roll = random.nextInt(100);
            if (roll < 60) {
                baseSleep = 0;
            } else if (roll < 85) {
                baseSleep = 1;
            } else {
                baseSleep = 2;
            }
        }

        if (t > 0.9) {
            baseSleep += random.nextInt(2);
        }

        if (random.nextInt(100) < 2) {
            baseSleep += random.nextInt(10) + 3;
        }

        if (personalitySpeed > 1.1 && baseSleep > 0) {
            baseSleep = Math.max(0, baseSleep - 1);
        }

        return baseSleep;
    }

    private Point calculateBezierPoint(double t, Point[] points) {
        if (points.length == 1) {
            return points[0];
        }

        Point[] newPoints = new Point[points.length - 1];
        for (int i = 0; i < newPoints.length; i++) {
            int x = (int)((1 - t) * points[i].x + t * points[i + 1].x);
            int y = (int)((1 - t) * points[i].y + t * points[i + 1].y);
            newPoints[i] = new Point(x, y);
        }

        return calculateBezierPoint(t, newPoints);
    }

    private void bezierMoveOffScreen() {
        int roll = random.nextInt(100);
        Point target;

        if (roll < 35) {
            target = new Point(-5 - random.nextInt(20), random.nextInt(400));
        } else if (roll < 60) {
            target = new Point(random.nextInt(150), -5 - random.nextInt(15));
        } else if (roll < 80) {
            target = new Point(770 + random.nextInt(40), 100 + random.nextInt(300));
        } else {
            target = new Point(200 + random.nextInt(400), 510 + random.nextInt(30));
        }

        if (random.nextInt(100) < 15) {
            Mouse.move(target);
        } else {
            bezierMouseMove(target);
        }

        resetFatigue();
    }

    private void bezierRandomMove() {
        Point current = Mouse.getPosition();
        if (current == null) return;

        int roll = random.nextInt(100);
        Point target;

        if (roll < 25) {
            int offsetX = random.nextInt(60) - 30;
            int offsetY = random.nextInt(50) - 25;
            target = new Point(
                    Math.max(10, Math.min(750, current.x + offsetX)),
                    Math.max(10, Math.min(490, current.y + offsetY))
            );
        } else if (roll < 50) {
            target = new Point(580 + random.nextInt(140), 220 + random.nextInt(200));
        } else if (roll < 70) {
            target = new Point(50 + random.nextInt(450), 420 + random.nextInt(70));
        } else if (roll < 85) {
            target = new Point(570 + random.nextInt(80), 20 + random.nextInt(80));
        } else {
            target = new Point(100 + random.nextInt(500), 100 + random.nextInt(300));
        }

        bezierMouseMove(target);
    }

    /**
     * Fast but human-like mouse movement for GE actions
     * - Very subtle curve (barely noticeable)
     * - Sometimes overshoots and comes back
     * - Random variations
     */
    private void fastMouseMove(Point target) {
        Point start = Mouse.getPosition();
        if (start == null) {
            Mouse.move(target);
            return;
        }

        double distance = Math.sqrt(Math.pow(target.x - start.x, 2) + Math.pow(target.y - start.y, 2));

        // Very short distance - just move
        if (distance < 20) {
            Mouse.move(target);
            return;
        }

        int behavior = random.nextInt(100);

        if (behavior < 40) {
            // 40% - Direct move (still human, DreamBot adds some variation)
            Mouse.move(target);
        }
        else if (behavior < 70) {
            // 30% - Tiny curve (very subtle, 1-3 pixels deviation max)
            moveTinyCurve(start, target, distance);
        }
        else if (behavior < 85) {
            // 15% - Overshoot then correct
            moveOvershoot(start, target, distance);
        }
        else if (behavior < 95) {
            // 10% - Undershoot then correct
            moveUndershoot(start, target, distance);
        }
        else {
            // 5% - Slight drift off then correct (like hand wobble)
            moveDrift(start, target);
        }
    }

    /**
     * Move with barely noticeable curve
     */
    private void moveTinyCurve(Point start, Point target, double distance) {
        // Calculate a midpoint with tiny deviation (1-4 pixels, not percentage based)
        int midX = (start.x + target.x) / 2;
        int midY = (start.y + target.y) / 2;

        // Tiny deviation - just 1-4 pixels perpendicular to path
        int deviation = 1 + random.nextInt(4);
        if (random.nextBoolean()) deviation = -deviation;

        // Apply perpendicular offset
        double angle = Math.atan2(target.y - start.y, target.x - start.x) + Math.PI / 2;
        int curveX = midX + (int)(Math.cos(angle) * deviation);
        int curveY = midY + (int)(Math.sin(angle) * deviation);

        // Move to midpoint with tiny curve, then to target
        Mouse.move(new Point(curveX, curveY));
        Sleep.sleep(random.nextInt(2)); // 0-1ms
        Mouse.move(target);
    }

    /**
     * Overshoot target then come back
     */
    private void moveOvershoot(Point start, Point target, double distance) {
        // Calculate direction
        double dirX = (target.x - start.x) / distance;
        double dirY = (target.y - start.y) / distance;

        // Overshoot by 5-20 pixels past target
        int overshootAmount = 5 + random.nextInt(16);
        int overshootX = target.x + (int)(dirX * overshootAmount);
        int overshootY = target.y + (int)(dirY * overshootAmount);

        // Add tiny perpendicular drift too (1-3 pixels)
        int drift = random.nextInt(4) - 2;
        overshootX += (int)(Math.cos(Math.atan2(dirY, dirX) + Math.PI/2) * drift);
        overshootY += (int)(Math.sin(Math.atan2(dirY, dirX) + Math.PI/2) * drift);

        // Move past target
        Mouse.move(new Point(overshootX, overshootY));

        // Small pause like "oops"
        Sleep.sleep(15 + random.nextInt(40));

        // Come back to target
        Mouse.move(target);
    }

    /**
     * Undershoot (stop short) then move to target
     */
    private void moveUndershoot(Point start, Point target, double distance) {
        // Stop 8-25 pixels short
        double stopRatio = 1.0 - ((8 + random.nextInt(18)) / distance);
        stopRatio = Math.max(0.7, stopRatio); // Don't stop too far

        int shortX = start.x + (int)((target.x - start.x) * stopRatio);
        int shortY = start.y + (int)((target.y - start.y) * stopRatio);

        // Move to short position
        Mouse.move(new Point(shortX, shortY));

        // Tiny pause
        Sleep.sleep(10 + random.nextInt(30));

        // Move to actual target
        Mouse.move(target);
    }

    /**
     * Drift slightly off course then correct
     */
    private void moveDrift(Point start, Point target) {
        // Move most of the way but drift 3-8 pixels to the side
        int almostX = start.x + (int)((target.x - start.x) * 0.85);
        int almostY = start.y + (int)((target.y - start.y) * 0.85);

        int drift = 3 + random.nextInt(6);
        if (random.nextBoolean()) drift = -drift;

        // Apply drift perpendicular to path
        double angle = Math.atan2(target.y - start.y, target.x - start.x) + Math.PI / 2;
        almostX += (int)(Math.cos(angle) * drift);
        almostY += (int)(Math.sin(angle) * drift);

        Mouse.move(new Point(almostX, almostY));
        Sleep.sleep(8 + random.nextInt(25));
        Mouse.move(target);
    }

    // ==================== END BEZIER SYSTEM v2 ====================

    @Override
    public void onStart() {
        logActivity("===========================================");
        logActivity("GE AUTO SELLER v3.8");
        logActivity("===========================================");
        logActivity("Paint overlay | Error recovery | Ready");

        SwingUtilities.invokeLater(this::createUI);
        new Thread(this::loadAllGEPrices).start();
    }

    // ==================== VARIANCE DELAY SYSTEM ====================

    private void tinyDelay() {
        int roll = random.nextInt(100);
        int delay;

        if (roll < 50) {
            delay = 50 + random.nextInt(80);
        } else if (roll < 80) {
            delay = 100 + random.nextInt(100);
        } else if (roll < 95) {
            delay = 180 + random.nextInt(150);
        } else {
            delay = 300 + random.nextInt(200);
        }

        Sleep.sleep(delay);
    }

    private void sellSmallDelay() {
        int roll = random.nextInt(100);
        int delay;

        if (roll < 35) {
            delay = 80 + random.nextInt(120);
        } else if (roll < 60) {
            delay = 150 + random.nextInt(150);
        } else if (roll < 80) {
            delay = 250 + random.nextInt(200);
        } else if (roll < 93) {
            delay = 400 + random.nextInt(300);
        } else {
            delay = 650 + random.nextInt(500);
        }

        Sleep.sleep(delay);
    }

    private void sellMediumDelay() {
        int roll = random.nextInt(100);
        int delay;

        if (roll < 30) {
            delay = 150 + random.nextInt(200);
        } else if (roll < 55) {
            delay = 300 + random.nextInt(250);
        } else if (roll < 75) {
            delay = 450 + random.nextInt(350);
        } else if (roll < 90) {
            delay = 700 + random.nextInt(500);
        } else {
            delay = 1000 + random.nextInt(800);
        }

        Sleep.sleep(delay);
    }

    private void humanDelay() {
        int roll = random.nextInt(100);
        int delay;

        if (roll < 25) {
            delay = 200 + random.nextInt(300);
        } else if (roll < 50) {
            delay = 400 + random.nextInt(400);
        } else if (roll < 70) {
            delay = 700 + random.nextInt(500);
        } else if (roll < 85) {
            delay = 1000 + random.nextInt(700);
        } else if (roll < 95) {
            delay = 1500 + random.nextInt(1000);
        } else {
            delay = 2500 + random.nextInt(2000);
        }

        if (random.nextInt(100) < 3) {
            int afkDelay = 4000 + random.nextInt(8000);
            logActivity("(AFK: " + (afkDelay / 1000) + "s)");
            delay += afkDelay;
        }

        Sleep.sleep(delay);
    }

    private void smallDelay() {
        int roll = random.nextInt(100);
        int delay;

        if (roll < 40) {
            delay = 100 + random.nextInt(150);
        } else if (roll < 70) {
            delay = 200 + random.nextInt(200);
        } else if (roll < 90) {
            delay = 350 + random.nextInt(300);
        } else {
            delay = 550 + random.nextInt(400);
        }

        Sleep.sleep(delay);
    }

    private void mediumDelay() {
        int roll = random.nextInt(100);
        int delay;

        if (roll < 30) {
            delay = 300 + random.nextInt(300);
        } else if (roll < 60) {
            delay = 500 + random.nextInt(400);
        } else if (roll < 85) {
            delay = 800 + random.nextInt(600);
        } else {
            delay = 1200 + random.nextInt(1000);
        }

        if (random.nextInt(100) < 5) {
            delay += 1500 + random.nextInt(2000);
        }

        Sleep.sleep(delay);
    }

    private void bankSearchDelay() {
        int roll = random.nextInt(100);
        int searchTime;

        if (roll < 45) {
            searchTime = 100 + random.nextInt(200);
        } else if (roll < 70) {
            searchTime = 250 + random.nextInt(300);
        } else if (roll < 85) {
            searchTime = 450 + random.nextInt(400);
        } else if (roll < 95) {
            searchTime = 750 + random.nextInt(600);
        } else {
            searchTime = 1200 + random.nextInt(1500);
        }

        Sleep.sleep(searchTime);
    }

    private void maybeDoRandomAction() {
        int roll = random.nextInt(100);

        if (roll < 4) {
            bezierRandomMove();
            Sleep.sleep(150 + random.nextInt(400));
        }
        else if (roll < 7) {
            Camera.rotateTo(random.nextInt(360), 250 + random.nextInt(130));
            Sleep.sleep(200 + random.nextInt(500));
        }
        else if (roll < 9) {
            if (Inventory.fullSlotCount() > 0) {
                List<Item> items = Inventory.all();
                if (!items.isEmpty()) {
                    Item randomItem = items.get(random.nextInt(items.size()));
                    if (randomItem != null && randomItem.getDestination() != null) {
                        Rectangle itemBounds = randomItem.getDestination().getBoundingBox();
                        if (itemBounds != null) {
                            int targetX = itemBounds.x + random.nextInt(Math.max(1, itemBounds.width));
                            int targetY = itemBounds.y + random.nextInt(Math.max(1, itemBounds.height));
                            bezierMouseMove(new Point(targetX, targetY));
                        }
                        Sleep.sleep(300 + random.nextInt(600));
                    }
                }
            }
        }
        else if (roll < 11) {
            int pauseTime = 1500 + random.nextInt(3000);
            Sleep.sleep(pauseTime);
        }
    }

    private void checkForMajorBreak() {
        itemsSoldSinceBreak++;

        int breakThreshold = 12 + random.nextInt(15);

        if (itemsSoldSinceBreak >= breakThreshold) {
            if (random.nextInt(100) < 35) {
                int breakTime = 8000 + random.nextInt(25000);
                logActivity("=== Break: " + (breakTime / 1000) + "s ===");

                bezierMoveOffScreen();

                Sleep.sleep(breakTime);

                bezierMouseMove(new Point(350 + random.nextInt(250), 250 + random.nextInt(150)));
                Sleep.sleep(400 + random.nextInt(600));
            }

            itemsSoldSinceBreak = 0;
        }
    }

    // ==================== BANK WITHDRAW HELPERS ====================

    /**
     * Ensure bank withdraw quantity is set to "All"
     */
    private void ensureWithdrawQuantityAll() {
        // Click the "All" quantity button in bank
        // Widget: 12, 38
        WidgetChild allButton = Widgets.get(12, 38);
        if (allButton != null && allButton.isVisible()) {
            allButton.interact();
            logActivity("Clicked All button");
            tinyDelay();
        } else {
            logActivity("All button not found (12,38)");
        }
    }

    /**
     * Human-like withdraw - mix of click (with All set) and right-click menu
     */
    private void withdrawItemHumanlike(int itemId) {
        Item bankItem = Bank.get(itemId);
        if (bankItem == null) return;

        int behavior = random.nextInt(100);

        if (behavior < 60) {
            // 60% - Use Bank.withdrawAll (DreamBot handles it)
            Bank.withdrawAll(itemId);
        }
        else {
            // 40% - Right-click and select "Withdraw-All" from menu
            // This is safer and always works
            withdrawViaRightClick(bankItem);
        }
    }

    /**
     * Withdraw using right-click menu (like a human who forgot All is set)
     */
    private void withdrawViaRightClick(Item bankItem) {
        if (bankItem == null) return;

        // Right click the item
        bankItem.interact("Withdraw-All");
        tinyDelay();
    }

    // ==================== UI CREATION ====================

    private void createUI() {
        mainFrame = new JFrame("GE Auto Seller v3.8");
        mainFrame.setSize(950, 750);
        mainFrame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        mainFrame.setLayout(new BorderLayout(10, 10));
        mainFrame.setAlwaysOnTop(true);

        JPanel mainPanel = createMainPanel();
        mainFrame.add(mainPanel);

        mainFrame.setLocationRelativeTo(null);
        mainFrame.setVisible(true);

        logActivity("UI ready - Open bank and click Refresh");
    }

    private JPanel createMainPanel() {
        JPanel mainPanel = new JPanel(new BorderLayout(10, 10));
        mainPanel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JPanel topContainer = new JPanel(new BorderLayout(5, 5));

        // Bank status panel
        JPanel bankStatusPanel = new JPanel(new FlowLayout(FlowLayout.LEFT));
        bankStatusPanel.setBorder(BorderFactory.createTitledBorder("Bank Status"));
        bankStatusLabel = new JLabel("OPEN YOUR BANK TO LOAD ITEMS");
        bankStatusLabel.setFont(new Font("Arial", Font.BOLD, 14));
        bankStatusLabel.setForeground(Color.RED);
        bankStatusPanel.add(bankStatusLabel);
        topContainer.add(bankStatusPanel, BorderLayout.NORTH);

        // Search panel
        JPanel searchPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 5));
        searchPanel.setBorder(BorderFactory.createTitledBorder("Search by Name"));

        searchPanel.add(new JLabel("Search:"));
        searchField = new JTextField(20);
        searchPanel.add(searchField);

        searchBtn = new JButton("Search");
        searchBtn.setBackground(new Color(100, 180, 255));
        searchBtn.addActionListener(e -> applySearchFilter());
        searchPanel.add(searchBtn);

        topContainer.add(searchPanel, BorderLayout.CENTER);

        // Filter panel
        JPanel filterPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 5));
        filterPanel.setBorder(BorderFactory.createTitledBorder("Filter by Price (Estimated)"));

        filterPanel.add(new JLabel("Min:"));
        minPriceField = new JTextField(8);
        filterPanel.add(minPriceField);

        filterPanel.add(new JLabel("Max:"));
        maxPriceField = new JTextField(8);
        filterPanel.add(maxPriceField);

        filterByUnitBtn = new JButton("Filter by Unit Price");
        filterByUnitBtn.setBackground(new Color(100, 150, 255));
        filterByUnitBtn.addActionListener(e -> applyPriceFilter(false));
        filterPanel.add(filterByUnitBtn);

        filterByTotalBtn = new JButton("Filter by Total Value");
        filterByTotalBtn.setBackground(new Color(100, 200, 150));
        filterByTotalBtn.addActionListener(e -> applyPriceFilter(true));
        filterPanel.add(filterByTotalBtn);

        topContainer.add(filterPanel, BorderLayout.SOUTH);

        mainPanel.add(topContainer, BorderLayout.NORTH);

        // Item table
        String[] columns = {"Select", "Item Name", "Item ID", "Quantity", "Est. Price", "Est. Total"};
        tableModel = new DefaultTableModel(columns, 0) {
            @Override
            public Class<?> getColumnClass(int column) {
                if (column == 0) return Boolean.class;
                return String.class;
            }
            @Override
            public boolean isCellEditable(int row, int column) {
                return column == 0;
            }
        };

        itemTable = new JTable(tableModel);
        itemTable.setRowHeight(25);
        itemTable.setFont(new Font("Arial", Font.PLAIN, 12));
        itemTable.getTableHeader().setFont(new Font("Arial", Font.BOLD, 12));

        itemTable.getColumnModel().getColumn(0).setPreferredWidth(50);
        itemTable.getColumnModel().getColumn(1).setPreferredWidth(200);
        itemTable.getColumnModel().getColumn(2).setPreferredWidth(70);
        itemTable.getColumnModel().getColumn(3).setPreferredWidth(80);
        itemTable.getColumnModel().getColumn(4).setPreferredWidth(100);
        itemTable.getColumnModel().getColumn(5).setPreferredWidth(100);

        tableModel.addTableModelListener(e -> {
            if (e.getColumn() == 0) {
                updateSelectedFromTable();
            }
        });

        JScrollPane tableScrollPane = new JScrollPane(itemTable);
        tableScrollPane.setPreferredSize(new Dimension(750, 200));
        mainPanel.add(tableScrollPane, BorderLayout.CENTER);

        // Bottom panel
        JPanel bottomPanel = new JPanel(new BorderLayout(10, 10));

        // Button panel 1 - Selection buttons
        JPanel buttonPanel1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 5));

        selectAllBtn = new JButton("Select All Visible");
        selectAllBtn.setBackground(new Color(100, 200, 100));
        selectAllBtn.addActionListener(e -> selectAllVisible());
        buttonPanel1.add(selectAllBtn);

        deselectAllBtn = new JButton("Deselect All");
        deselectAllBtn.setBackground(new Color(200, 100, 100));
        deselectAllBtn.addActionListener(e -> deselectAll());
        buttonPanel1.add(deselectAllBtn);

        refreshBtn = new JButton("Refresh Bank");
        refreshBtn.setBackground(new Color(150, 150, 200));
        refreshBtn.addActionListener(e -> {
            if (Bank.isOpen()) {
                loadBankData();
                refreshTableData();
            } else {
                logActivity("ERROR: Bank not open!");
                JOptionPane.showMessageDialog(mainFrame, "Open your bank first!", "Error", JOptionPane.ERROR_MESSAGE);
            }
        });
        buttonPanel1.add(refreshBtn);

        JButton clearFiltersBtn = new JButton("Clear Filters");
        clearFiltersBtn.setBackground(new Color(200, 200, 100));
        clearFiltersBtn.addActionListener(e -> clearAllFilters());
        buttonPanel1.add(clearFiltersBtn);

        // Two-Way Price Protection Panel
        JPanel priceProtectionPanel = new JPanel();
        priceProtectionPanel.setLayout(new BoxLayout(priceProtectionPanel, BoxLayout.Y_AXIS));
        priceProtectionPanel.setBorder(BorderFactory.createTitledBorder("Price Protection"));

        // Underselling protection row
        JPanel undersellingPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 3));

        undersellingToggle = new JToggleButton("ON", true);
        undersellingToggle.setPreferredSize(new Dimension(55, 25));
        undersellingToggle.setBackground(new Color(100, 200, 100));
        undersellingToggle.addActionListener(e -> {
            undersellingProtectionEnabled = undersellingToggle.isSelected();
            if (undersellingProtectionEnabled) {
                undersellingToggle.setText("ON");
                undersellingToggle.setBackground(new Color(100, 200, 100));
            } else {
                undersellingToggle.setText("OFF");
                undersellingToggle.setBackground(new Color(200, 100, 100));
            }
            updateProtectionStatus();
        });
        undersellingPanel.add(undersellingToggle);

        undersellingPanel.add(new JLabel("Underselling: Skip if GE price is"));

        undersellingPercentField = new JTextField("15", 3);
        undersellingPercentField.addActionListener(e -> applyUndersellingPercent());
        undersellingPanel.add(undersellingPercentField);

        undersellingPanel.add(new JLabel("% BELOW estimate"));

        undersellingStatusLabel = new JLabel("(protects from selling too cheap)");
        undersellingStatusLabel.setFont(new Font("Arial", Font.ITALIC, 10));
        undersellingStatusLabel.setForeground(new Color(100, 100, 100));
        undersellingPanel.add(undersellingStatusLabel);

        priceProtectionPanel.add(undersellingPanel);

        // Overselling protection row
        JPanel oversellingPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 3));

        oversellingToggle = new JToggleButton("ON", true);
        oversellingToggle.setPreferredSize(new Dimension(55, 25));
        oversellingToggle.setBackground(new Color(100, 200, 100));
        oversellingToggle.addActionListener(e -> {
            oversellingProtectionEnabled = oversellingToggle.isSelected();
            if (oversellingProtectionEnabled) {
                oversellingToggle.setText("ON");
                oversellingToggle.setBackground(new Color(100, 200, 100));
            } else {
                oversellingToggle.setText("OFF");
                oversellingToggle.setBackground(new Color(200, 100, 100));
            }
            updateProtectionStatus();
        });
        oversellingPanel.add(oversellingToggle);

        oversellingPanel.add(new JLabel("Manipulation: Skip if GE price is"));

        oversellingPercentField = new JTextField("50", 3);
        oversellingPercentField.addActionListener(e -> applyOversellingPercent());
        oversellingPanel.add(oversellingPercentField);

        oversellingPanel.add(new JLabel("% ABOVE estimate"));

        oversellingStatusLabel = new JLabel("(protects from fake high prices)");
        oversellingStatusLabel.setFont(new Font("Arial", Font.ITALIC, 10));
        oversellingStatusLabel.setForeground(new Color(100, 100, 100));
        oversellingPanel.add(oversellingStatusLabel);

        priceProtectionPanel.add(oversellingPanel);

        // Discount panel
        JPanel discountPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 5));
        discountPanel.setBorder(BorderFactory.createTitledBorder("Sell Price"));

        discountPanel.add(new JLabel("Click -5% button:"));

        String[] discountOptions = {
                "0 times (GE Price)",
                "1 time (-5%)",
                "2 times (-10%)",
                "3 times (-15%)",
                "4 times (-20%)"
        };

        discountComboBox = new JComboBox<>(discountOptions);
        discountComboBox.setSelectedIndex(1);
        discountComboBox.setFont(new Font("Arial", Font.BOLD, 12));
        discountComboBox.setPreferredSize(new Dimension(150, 28));
        discountComboBox.addActionListener(e -> {
            discountClicks = discountComboBox.getSelectedIndex();
            logActivity("Discount: -" + (discountClicks * 5) + "%");
        });
        discountPanel.add(discountComboBox);

        discountPanel.add(Box.createHorizontalStrut(30));

        startBtn = new JButton("START SELLING");
        startBtn.setBackground(new Color(255, 215, 0));
        startBtn.setFont(new Font("Arial", Font.BOLD, 14));
        startBtn.setPreferredSize(new Dimension(150, 35));
        startBtn.addActionListener(e -> startSelling());
        discountPanel.add(startBtn);

        // Combine all button panels
        JPanel allButtonsPanel = new JPanel();
        allButtonsPanel.setLayout(new BoxLayout(allButtonsPanel, BoxLayout.Y_AXIS));
        allButtonsPanel.add(buttonPanel1);
        allButtonsPanel.add(priceProtectionPanel);
        allButtonsPanel.add(discountPanel);

        bottomPanel.add(allButtonsPanel, BorderLayout.NORTH);

        // Status panel
        JPanel statusPanel = new JPanel(new GridLayout(3, 1, 5, 5));
        statusPanel.setBorder(BorderFactory.createTitledBorder("Status & Live Stats"));

        selectedLabel = new JLabel("Selected: 0 items");
        selectedLabel.setFont(new Font("Arial", Font.BOLD, 14));
        statusPanel.add(selectedLabel);

        statsLabel = new JLabel("Sold: 0 | Skipped: 0 | Failed: 0 | Unsold: 0");
        statsLabel.setFont(new Font("Arial", Font.BOLD, 12));
        statsLabel.setForeground(new Color(0, 100, 0));
        statusPanel.add(statsLabel);

        statusLabel = new JLabel("Status: Waiting for prices...");
        statusLabel.setFont(new Font("Arial", Font.PLAIN, 12));
        statusPanel.add(statusLabel);

        bottomPanel.add(statusPanel, BorderLayout.CENTER);

        // Log area
        logArea = new JTextArea(4, 50);
        logArea.setEditable(false);
        logArea.setFont(new Font("Monospaced", Font.PLAIN, 11));
        JScrollPane logScrollPane = new JScrollPane(logArea);
        logScrollPane.setBorder(BorderFactory.createTitledBorder("Activity Log"));

        bottomPanel.add(logScrollPane, BorderLayout.SOUTH);

        mainPanel.add(bottomPanel, BorderLayout.SOUTH);

        return mainPanel;
    }

    private void applyUndersellingPercent() {
        try {
            int percent = Integer.parseInt(undersellingPercentField.getText().trim());
            if (percent < 0 || percent > 100) {
                JOptionPane.showMessageDialog(mainFrame, "Enter a value between 0 and 100", "Error", JOptionPane.ERROR_MESSAGE);
                return;
            }
            undersellingProtectionPercent = percent;
            logActivity("Underselling protection: " + percent + "%");
        } catch (NumberFormatException e) {
            JOptionPane.showMessageDialog(mainFrame, "Enter a valid number", "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void applyOversellingPercent() {
        try {
            int percent = Integer.parseInt(oversellingPercentField.getText().trim());
            if (percent < 0 || percent > 500) {
                JOptionPane.showMessageDialog(mainFrame, "Enter a value between 0 and 500", "Error", JOptionPane.ERROR_MESSAGE);
                return;
            }
            oversellingProtectionPercent = percent;
            logActivity("Manipulation protection: " + percent + "%");
        } catch (NumberFormatException e) {
            JOptionPane.showMessageDialog(mainFrame, "Enter a valid number", "Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void updateProtectionStatus() {
        // Status is shown inline, no need for separate label update
    }

    // Two-way price check
    private boolean shouldSkipItem(int estimatedPrice, int actualGEPrice) {
        if (estimatedPrice <= 0 || actualGEPrice <= 0) return false;

        // Calculate percentage difference
        double percentBelow = ((double)(estimatedPrice - actualGEPrice) / estimatedPrice) * 100;
        double percentAbove = ((double)(actualGEPrice - estimatedPrice) / estimatedPrice) * 100;

        // Check underselling protection (GE price too LOW)
        if (undersellingProtectionEnabled && percentBelow >= undersellingProtectionPercent) {
            logActivity("SKIP (underselling): GE " + formatGold(actualGEPrice) + " is " +
                    String.format("%.0f", percentBelow) + "% below estimate " + formatGold(estimatedPrice));
            return true;
        }

        // Check overselling protection (GE price suspiciously HIGH)
        if (oversellingProtectionEnabled && percentAbove >= oversellingProtectionPercent) {
            logActivity("SKIP (manipulation?): GE " + formatGold(actualGEPrice) + " is " +
                    String.format("%.0f", percentAbove) + "% above estimate " + formatGold(estimatedPrice));
            return true;
        }

        return false;
    }

    private void logActivity(String message) {
        String timestamp = timeFormat.format(new Date());
        String logEntry = "[" + timestamp + "] " + message;

        log(logEntry);

        if (logArea != null) {
            SwingUtilities.invokeLater(() -> {
                logArea.append(logEntry + "\n");
                logArea.setCaretPosition(logArea.getDocument().getLength());
            });
        }
    }

    private void updateStatus(String status) {
        if (statusLabel != null) {
            SwingUtilities.invokeLater(() -> statusLabel.setText("Status: " + status));
        }
    }

    private void updateLiveStats() {
        if (statsLabel != null) {
            int pending = Math.max(0, itemsToSell.size() - currentWithdrawIndex);
            final int p = pending;
            SwingUtilities.invokeLater(() -> {
                statsLabel.setText("Sold: " + totalOffersCreated +
                        " | Skip: " + totalItemsSkippedPrice +
                        " | Fail: " + totalItemsFailedToSell +
                        " | Unsold: " + totalItemsUnsold +
                        " | Left: " + p);
            });
        }
    }

    private void updateBankStatus(boolean isOpen) {
        if (bankStatusLabel != null) {
            SwingUtilities.invokeLater(() -> {
                if (isOpen) {
                    bankStatusLabel.setText("Bank OPEN - Items loaded!");
                    bankStatusLabel.setForeground(new Color(0, 150, 0));
                } else {
                    bankStatusLabel.setText("OPEN YOUR BANK TO LOAD ITEMS");
                    bankStatusLabel.setForeground(Color.RED);
                }
            });
        }
    }

    private void updateSelectedLabel() {
        if (selectedLabel != null) {
            int count = selectedItemIds.size();
            SwingUtilities.invokeLater(() ->
                    selectedLabel.setText("Selected: " + count + " items | Discount: -" + (discountClicks * 5) + "%")
            );
        }
    }

    @Override
    public int onLoop() {
        try {
            // Check if logged out
            if (scriptRunning && !Client.isLoggedIn()) {
                log("Logged out - waiting for login...");
                return 3000;
            }

            if (currentPhase == Phase.ITEM_SELECTION) {
                updateBankStatus(Bank.isOpen());
            }

            switch (currentPhase) {
                case LOADING_PRICES:
                    if (pricesLoaded) {
                        currentPhase = Phase.ITEM_SELECTION;
                        logActivity("Prices loaded! Open bank and click Refresh");
                        updateStatus("Ready - Open bank and click Refresh");
                    }
                    return 500;

                case ITEM_SELECTION:
                    if (Bank.isOpen() && !bankDataLoaded) {
                        loadBankData();
                        refreshTableData();
                        updateBankStatus(true);
                    }
                    if (!Bank.isOpen() && bankDataLoaded) {
                        bankDataLoaded = false;
                        updateBankStatus(false);
                    }
                    return 500;

                case DEPOSIT_INVENTORY:
                    return handleDepositInventory();

                case WITHDRAWING:
                    return handleWithdrawing();

                case SELLING:
                    return handleSelling();

                case WAITING_FOR_SALES:
                    return handleWaitingForSales();

                case COLLECTING:
                    return handleCollecting();

                case FINISHED:
                    return 1000;
            }
        } catch (Exception e) {
            log("Error in onLoop: " + e.getMessage());
            return 1000;
        }

        return 500;
    }

    private void loadAllGEPrices() {
        logActivity("Fetching GE prices...");
        updateStatus("Loading prices...");

        try {
            URL url = new URL("https://prices.runescape.wiki/api/v1/osrs/latest");
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "GE Auto Seller");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);

            if (conn.getResponseCode() == 200) {
                BufferedReader in = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder response = new StringBuilder();
                String line;

                while ((line = in.readLine()) != null) {
                    response.append(line);
                }
                in.close();

                parseGEPrices(response.toString());
                logActivity("Loaded " + priceCache.size() + " prices");
            } else {
                logActivity("ERROR: Failed to fetch prices");
            }

        } catch (Exception e) {
            logActivity("ERROR: " + e.getMessage());
        }

        pricesLoaded = true;
    }

    private void parseGEPrices(String json) {
        try {
            int index = 0;
            while (index < json.length()) {
                int idStart = json.indexOf("\"", index);
                if (idStart == -1) break;

                int idEnd = json.indexOf("\"", idStart + 1);
                if (idEnd == -1) break;

                String idStr = json.substring(idStart + 1, idEnd);

                try {
                    int itemId = Integer.parseInt(idStr);

                    int lowIndex = json.indexOf("\"low\":", idEnd);
                    if (lowIndex != -1 && lowIndex < idEnd + 150) {
                        int priceStart = lowIndex + 6;
                        int priceEnd = priceStart;

                        while (priceEnd < json.length() &&
                                (Character.isDigit(json.charAt(priceEnd)) || json.charAt(priceEnd) == '-')) {
                            priceEnd++;
                        }

                        if (priceEnd > priceStart) {
                            String priceStr = json.substring(priceStart, priceEnd);
                            if (!priceStr.equals("null") && !priceStr.isEmpty()) {
                                int price = Integer.parseInt(priceStr);
                                if (price > 0) {
                                    priceCache.put(itemId, price);
                                }
                            }
                        }
                    }
                } catch (NumberFormatException ignored) {}

                index = idEnd + 1;
            }
        } catch (Exception e) {
            logActivity("Parse error: " + e.getMessage());
        }
    }

    private void loadBankData() {
        allBankItems.clear();

        List<Item> bankItems = Bank.all();

        for (Item item : bankItems) {
            if (item != null) {
                int itemId = item.getId();
                String name = item.getName();
                int quantity = item.getAmount();

                // SKIP items with zero quantity
                if (quantity <= 0) continue;

                // Skip coins
                if (itemId == 995 || name.equalsIgnoreCase("coins")) continue;

                // Skip known untradeable items
                if (isUntradeable(itemId, name)) continue;

                // Check if item has a price in Wiki API
                // No price = untradeable (Wiki only has tradeable items)
                int price = priceCache.getOrDefault(itemId, -1);

                // Also check noted version (itemId - 1) for some items
                if (price == -1) {
                    price = priceCache.getOrDefault(itemId - 1, -1);
                }

                allBankItems.add(new BankItemInfo(itemId, name, quantity, price));
            }
        }

        allBankItems.sort((a, b) -> {
            // No price (-1) at bottom (likely untradeable)
            if (a.price < 0 && b.price < 0) return 0;
            if (a.price < 0) return 1;
            if (b.price < 0) return -1;
            return Long.compare(b.getTotalValue(), a.getTotalValue());
        });

        filteredItems = new ArrayList<>(allBankItems);
        bankDataLoaded = true;

        // Count categories
        int priced = 0, noPrice = 0;
        for (BankItemInfo item : allBankItems) {
            if (item.price == -1) noPrice++;
            else priced++;
        }

        logActivity("Loaded: " + priced + " tradeable | " + noPrice + " no price (untradeable?)");
        updateStatus("Bank loaded!");
    }

    // No longer needed - we use Wiki API to determine tradeability
    private boolean isUntradeable(int itemId, String name) {
        // Check hardcoded untradeable IDs
        if (untradeableIds.contains(itemId)) return true;

        // Check by name patterns
        String n = name.toLowerCase();
        return n.contains("tokkul") || n.contains("void") || n.contains("graceful") ||
                n.contains("untradeable") || n.contains("pet");
    }

    private void refreshTableData() {
        if (tableModel == null) return;

        SwingUtilities.invokeLater(() -> {
            tableModel.setRowCount(0);

            for (BankItemInfo item : filteredItems) {
                boolean sel = selectedItemIds.contains(item.itemId);

                String price;
                String total;

                if (item.price == -1) {
                    // No price in Wiki = likely untradeable
                    price = "No price";
                    total = "-";
                } else {
                    // Has price = tradeable
                    price = "~" + formatGold(item.price);
                    total = "~" + formatGold(item.getTotalValue());
                }

                tableModel.addRow(new Object[]{sel, item.name, item.itemId, formatNumber(item.quantity), price, total});
            }

            updateSelectedLabel();
        });
    }

    private void applySearchFilter() {
        String search = searchField.getText().toLowerCase().trim();
        minPriceField.setText("");
        maxPriceField.setText("");

        filteredItems.clear();
        for (BankItemInfo item : allBankItems) {
            if (search.isEmpty() || item.name.toLowerCase().contains(search)) {
                filteredItems.add(item);
            }
        }

        logActivity("Found " + filteredItems.size() + " items");
        refreshTableData();
    }

    private void applyPriceFilter(boolean byTotal) {
        searchField.setText("");

        long min = 0, max = Long.MAX_VALUE;

        try {
            if (!minPriceField.getText().trim().isEmpty())
                min = Long.parseLong(minPriceField.getText().trim());
        } catch (NumberFormatException ignored) {}

        try {
            if (!maxPriceField.getText().trim().isEmpty())
                max = Long.parseLong(maxPriceField.getText().trim());
        } catch (NumberFormatException ignored) {}

        final long fMin = min, fMax = max;

        filteredItems.clear();
        for (BankItemInfo item : allBankItems) {
            if (item.price > 0) {
                long val = byTotal ? item.getTotalValue() : item.price;
                if (val >= fMin && val <= fMax) {
                    filteredItems.add(item);
                }
            }
        }

        logActivity("Filtered: " + filteredItems.size() + " items");
        refreshTableData();
    }

    private void clearAllFilters() {
        searchField.setText("");
        minPriceField.setText("");
        maxPriceField.setText("");
        filteredItems = new ArrayList<>(allBankItems);
        logActivity("Showing all " + allBankItems.size() + " items");
        refreshTableData();
    }

    private void updateSelectedFromTable() {
        for (int i = 0; i < tableModel.getRowCount(); i++) {
            Boolean sel = (Boolean) tableModel.getValueAt(i, 0);
            BankItemInfo item = filteredItems.get(i);

            // Warn if selecting item with no price
            if (item.price == -1 && sel != null && sel) {
                logActivity("Warning: " + item.name + " has no price data");
            }

            if (sel != null && sel) {
                selectedItemIds.add(item.itemId);
            } else if (sel != null) {
                selectedItemIds.remove(item.itemId);
            }
        }
        updateSelectedLabel();
    }

    private void selectAllVisible() {
        int selected = 0;
        int skippedNoPrice = 0;

        for (int i = 0; i < tableModel.getRowCount(); i++) {
            BankItemInfo item = filteredItems.get(i);

            // Don't select items with no price (likely untradeable)
            if (item.price == -1) {
                tableModel.setValueAt(false, i, 0);
                skippedNoPrice++;
                continue;
            }

            tableModel.setValueAt(true, i, 0);
            selectedItemIds.add(item.itemId);
            selected++;
        }
        updateSelectedLabel();

        if (skippedNoPrice > 0) {
            logActivity("Selected " + selected + " items (skipped " + skippedNoPrice + " with no price)");
        } else {
            logActivity("Selected " + selected + " items");
        }
    }

    private void deselectAll() {
        for (int i = 0; i < tableModel.getRowCount(); i++) {
            tableModel.setValueAt(false, i, 0);
        }
        selectedItemIds.clear();
        updateSelectedLabel();
    }

    private void startSelling() {
        if (selectedItemIds.isEmpty()) {
            JOptionPane.showMessageDialog(mainFrame, "No items selected!", "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }

        // Check for items with no price data
        List<String> noPriceItems = new ArrayList<>();
        for (BankItemInfo item : allBankItems) {
            if (selectedItemIds.contains(item.itemId) && item.price <= 0) {
                noPriceItems.add(item.name);
            }
        }

        if (!noPriceItems.isEmpty()) {
            String itemList = noPriceItems.size() > 5
                    ? String.join(", ", noPriceItems.subList(0, 5)) + "... and " + (noPriceItems.size() - 5) + " more"
                    : String.join(", ", noPriceItems);

            int warning = JOptionPane.showConfirmDialog(mainFrame,
                    "Warning: " + noPriceItems.size() + " item(s) have no price data:\n\n" +
                            itemList + "\n\n" +
                            "These may be untradeable or have no GE price.\n" +
                            "Continue anyway?",
                    "No Price Data", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);

            if (warning != JOptionPane.YES_OPTION) return;
        }

        totalItemsSelected = selectedItemIds.size();
        totalItemsSkippedPrice = 0;
        totalItemsFailedToSell = 0;
        totalOffersCreated = 0;
        totalItemsSold = 0;
        totalItemsUnsold = 0;
        itemsProcessedThisSession = 0;
        startTime = System.currentTimeMillis();
        actionsSinceBreak = 0;
        itemsSoldSinceBreak = 0;
        isRetryRound = false;

        itemsToSell.clear();
        itemsSkippedPrice.clear();
        itemsToRetry.clear();
        itemsFailedFinal.clear();
        retriedItemIds.clear();

        logActivity("===========================================");
        logActivity("STARTING - " + selectedItemIds.size() + " items | -" + (discountClicks * 5) + "% discount");
        if (undersellingProtectionEnabled) {
            logActivity("Underselling protection: Skip if " + undersellingProtectionPercent + "%+ below estimate");
        } else {
            logActivity("Underselling protection: OFF");
        }
        if (oversellingProtectionEnabled) {
            logActivity("Manipulation protection: Skip if " + oversellingProtectionPercent + "%+ above estimate");
        } else {
            logActivity("Manipulation protection: OFF");
        }
        logActivity("===========================================");

        for (BankItemInfo item : allBankItems) {
            if (selectedItemIds.contains(item.itemId)) {
                itemsToSell.add(item);
            }
        }

        if (itemsToSell.isEmpty()) {
            JOptionPane.showMessageDialog(mainFrame, "No valid items!", "Error", JOptionPane.ERROR_MESSAGE);
            return;
        }

        updateLiveStats();

        String underText = undersellingProtectionEnabled ?
                "Underselling: " + undersellingProtectionPercent + "% below" : "Underselling: OFF";
        String overText = oversellingProtectionEnabled ?
                "Manipulation: " + oversellingProtectionPercent + "% above" : "Manipulation: OFF";

        int confirm = JOptionPane.showConfirmDialog(mainFrame,
                "Sell " + itemsToSell.size() + " items?\n" +
                        "Discount: -" + (discountClicks * 5) + "%\n" +
                        underText + "\n" +
                        overText + "\n" +
                        "Max 2 attempts per item",
                "Confirm", JOptionPane.YES_NO_OPTION);

        if (confirm != JOptionPane.YES_OPTION) return;

        // Close UI window and start paint
        scriptRunning = true;
        totalGPMade = 0;

        // Force close the window
        if (mainFrame != null) {
            mainFrame.setVisible(false);
            mainFrame.dispose();
            mainFrame = null;
        }

        currentWithdrawIndex = 0;
        offersCreated = 0;
        currentPhase = Phase.DEPOSIT_INVENTORY;

        if (GrandExchange.isOpen()) {
            GrandExchange.close();
            Sleep.sleepUntil(() -> !GrandExchange.isOpen(), 2000);
        }
    }

    private void setUIEnabled(boolean enabled) {
        SwingUtilities.invokeLater(() -> {
            selectAllBtn.setEnabled(enabled);
            deselectAllBtn.setEnabled(enabled);
            startBtn.setEnabled(enabled);
            refreshBtn.setEnabled(enabled);
            filterByUnitBtn.setEnabled(enabled);
            filterByTotalBtn.setEnabled(enabled);
            searchBtn.setEnabled(enabled);
            discountComboBox.setEnabled(enabled);
            itemTable.setEnabled(enabled);
            undersellingToggle.setEnabled(enabled);
            oversellingToggle.setEnabled(enabled);
            undersellingPercentField.setEnabled(enabled);
            oversellingPercentField.setEnabled(enabled);
        });
    }

    private int handleDepositInventory() {
        if (!Bank.isOpen()) {
            Bank.open();
            Sleep.sleepUntil(Bank::isOpen, 4000);
            if (!Bank.isOpen()) return 800;
            humanDelay();
            return 300;
        }

        boolean hasItems = false;
        for (Item item : Inventory.all()) {
            if (item != null && item.getId() != 995) {
                hasItems = true;
                break;
            }
        }

        if (hasItems) {
            Bank.depositAllItems();
            sellMediumDelay();
            return 300;
        }

        logActivity("Starting withdrawals...");
        currentPhase = Phase.WITHDRAWING;

        Bank.setWithdrawMode(BankMode.NOTE);
        sellSmallDelay();

        // Set quantity to ALL
        ensureWithdrawQuantityAll();
        sellMediumDelay();

        return 300;
    }

    private int handleWithdrawing() {
        updateLiveStats();

        int inventorySpace = 28 - Inventory.fullSlotCount();

        if (currentWithdrawIndex >= itemsToSell.size() || inventorySpace <= 0) {
            int itemsInInventory = 0;
            for (Item item : Inventory.all()) {
                if (item != null && item.getId() != 995) itemsInInventory++;
            }

            if (itemsInInventory > 0) {
                logActivity("Selling " + itemsInInventory + " items...");
                currentPhase = Phase.SELLING;

                if (Bank.isOpen()) {
                    Bank.close();
                    Sleep.sleepUntil(() -> !Bank.isOpen(), 2000);
                    sellMediumDelay();
                }
            } else if (currentWithdrawIndex >= itemsToSell.size()) {
                if (!itemsToRetry.isEmpty() && !isRetryRound) {
                    logActivity("=== RETRY: " + itemsToRetry.size() + " items ===");
                    isRetryRound = true;

                    for (BankItemInfo item : itemsToRetry) {
                        retriedItemIds.add(item.itemId);
                    }

                    itemsToSell.clear();
                    itemsToSell.addAll(itemsToRetry);
                    itemsToRetry.clear();
                    currentWithdrawIndex = 0;
                    return 300;
                }

                logActivity("All done!");
                currentPhase = Phase.COLLECTING;
                collectWaitStartTime = System.currentTimeMillis();
            }
            return 300;
        }

        if (!Bank.isOpen()) {
            Bank.open();
            Sleep.sleepUntil(Bank::isOpen, 4000);
            if (!Bank.isOpen()) return 800;
            sellMediumDelay();

            // Set withdraw mode to NOTE
            Bank.setWithdrawMode(BankMode.NOTE);
            sellSmallDelay();

            // Set quantity to ALL
            ensureWithdrawQuantityAll();
            sellSmallDelay();

            return 300;
        }

        // Batch withdraw
        int batchSize;
        int roll = random.nextInt(100);

        if (roll < 15) {
            batchSize = 2;
        } else if (roll < 35) {
            batchSize = 3 + random.nextInt(2);
        } else if (roll < 60) {
            batchSize = 5 + random.nextInt(2);
        } else if (roll < 85) {
            batchSize = 7 + random.nextInt(3);
        } else {
            batchSize = 10 + random.nextInt(4);
        }

        int withdrawn = 0;
        String roundLabel = isRetryRound ? " [R]" : "";

        while (withdrawn < batchSize &&
                currentWithdrawIndex < itemsToSell.size() &&
                Inventory.fullSlotCount() < 28) {

            BankItemInfo item = itemsToSell.get(currentWithdrawIndex);

            if (!Bank.contains(item.itemId)) {
                currentWithdrawIndex++;
                continue;
            }

            bankSearchDelay();

            if (random.nextInt(100) < 2) {
                Sleep.sleep(150 + random.nextInt(300));
            }

            // Human-like withdraw behavior
            withdrawItemHumanlike(item.itemId);
            logActivity("Withdrew: " + item.name + roundLabel);

            int betweenRoll = random.nextInt(100);
            int betweenDelay;

            if (betweenRoll < 40) {
                betweenDelay = 60 + random.nextInt(100);
            } else if (betweenRoll < 70) {
                betweenDelay = 120 + random.nextInt(150);
            } else if (betweenRoll < 90) {
                betweenDelay = 200 + random.nextInt(200);
            } else {
                betweenDelay = 350 + random.nextInt(350);
            }

            Sleep.sleep(betweenDelay);

            currentWithdrawIndex++;
            withdrawn++;

            if (withdrawn >= 2 && random.nextInt(100) < 8) {
                break;
            }
        }

        updateStatus("Withdrawn " + withdrawn + " | " + currentWithdrawIndex + "/" + itemsToSell.size());

        if (withdrawn > 0) {
            int afterRoll = random.nextInt(100);
            int afterDelay;

            if (afterRoll < 30) {
                afterDelay = 150 + random.nextInt(250);
            } else if (afterRoll < 55) {
                afterDelay = 300 + random.nextInt(350);
            } else if (afterRoll < 75) {
                afterDelay = 550 + random.nextInt(450);
            } else if (afterRoll < 90) {
                afterDelay = 900 + random.nextInt(800);
            } else {
                afterDelay = 1600 + random.nextInt(2000);
            }

            Sleep.sleep(afterDelay);

            if (random.nextInt(100) < 10) {
                maybeDoRandomAction();
            }
        }

        actionsSinceBreak++;
        if (actionsSinceBreak >= 5 + random.nextInt(6)) {
            if (random.nextInt(100) < 25) {
                int breakTime = 5000 + random.nextInt(15000);
                logActivity("=== Break: " + (breakTime / 1000) + "s ===");

                if (random.nextBoolean()) {
                    bezierMoveOffScreen();
                }

                Sleep.sleep(breakTime);

                bezierMouseMove(new Point(350 + random.nextInt(250), 250 + random.nextInt(150)));
                Sleep.sleep(300 + random.nextInt(500));
            }
            actionsSinceBreak = 0;
        }

        return 100;
    }

    private int handleSelling() {
        updateLiveStats();

        if (!GrandExchange.isOpen()) {
            if (Bank.isOpen()) {
                Bank.close();
                Sleep.sleepUntil(() -> !Bank.isOpen(), 2000);
                sellSmallDelay();
                return 200;
            }

            NPC clerk = NPCs.closest("Grand Exchange Clerk");
            if (clerk != null) {
                clerk.interact("Exchange");
                Sleep.sleepUntil(GrandExchange::isOpen, 5000);

                if (GrandExchange.isOpen()) {
                    geOpenFailCount = 0; // Reset on success
                    sellMediumDelay();
                } else {
                    geOpenFailCount++;
                    log("GE failed to open (" + geOpenFailCount + "/" + MAX_GE_OPEN_FAILS + ")");

                    if (geOpenFailCount >= MAX_GE_OPEN_FAILS) {
                        log("Too many GE open failures - stopping script");
                        currentPhase = Phase.FINISHED;
                        scriptRunning = false;
                        return 1000;
                    }

                    // Try walking closer or waiting
                    Sleep.sleep(1000 + random.nextInt(2000));
                }
            } else {
                log("No GE clerk found!");
                Sleep.sleep(2000);
            }
            return 500;
        }

        // GE is open - reset fail counter
        geOpenFailCount = 0;

        boolean hasItems = false;
        for (Item item : Inventory.all()) {
            if (item != null && item.getId() != 995) {
                hasItems = true;
                break;
            }
        }

        if (!hasItems) {
            logActivity("Inventory empty, withdrawing more...");
            currentPhase = Phase.WITHDRAWING;

            if (GrandExchange.isOpen()) {
                GrandExchange.close();
                Sleep.sleepUntil(() -> !GrandExchange.isOpen(), 2000);
                sellSmallDelay();
            }
            return 200;
        }

        int emptySlots = getEmptyGESlots();

        if (emptySlots == 0) {
            logActivity("GE full, waiting...");
            saleWaitStartTime = System.currentTimeMillis();
            currentPhase = Phase.WAITING_FOR_SALES;
            return 500;
        }

        Item itemToSell = null;
        for (Item item : Inventory.all()) {
            if (item != null && item.getId() != 995) {
                itemToSell = item;
                break;
            }
        }

        if (itemToSell == null) {
            currentPhase = Phase.WITHDRAWING;
            return 200;
        }

        int itemId = itemToSell.getId();
        String itemName = itemToSell.getName();
        int quantity = Inventory.count(itemId);

        String label = isRetryRound ? " [R]" : "";
        logActivity("Selling: " + itemName + " x" + quantity + label);

        boolean success = sellItemWithDiscount(itemId, itemName, quantity);

        if (success) {
            logActivity("OK: " + itemName);
            offersCreated++;
            totalOffersCreated++;
            itemsProcessedThisSession++;

            int afterRoll = random.nextInt(100);
            int afterDelay;

            if (afterRoll < 35) {
                afterDelay = 150 + random.nextInt(250);
            } else if (afterRoll < 60) {
                afterDelay = 300 + random.nextInt(350);
            } else if (afterRoll < 80) {
                afterDelay = 550 + random.nextInt(450);
            } else if (afterRoll < 93) {
                afterDelay = 900 + random.nextInt(700);
            } else {
                afterDelay = 1400 + random.nextInt(1200);
            }

            Sleep.sleep(afterDelay);

            if (random.nextInt(100) < 6) {
                maybeDoRandomAction();
            }

            checkForMajorBreak();

        } else {
            logActivity("FAIL: " + itemName);
            totalItemsFailedToSell++;
            itemsProcessedThisSession++;
        }

        updateLiveStats();
        return 150;
    }

    private int handleWaitingForSales() {
        updateLiveStats();

        if (!GrandExchange.isOpen()) {
            NPC clerk = NPCs.closest("Grand Exchange Clerk");
            if (clerk != null) {
                clerk.interact("Exchange");
                Sleep.sleepUntil(GrandExchange::isOpen, 4000);
            }
            return 800;
        }

        int emptySlots = getEmptyGESlots();
        if (emptySlots > 0) {
            logActivity("Slot free, continuing...");
            currentPhase = Phase.SELLING;
            return 300;
        }

        if (GrandExchange.isReadyToCollect()) {
            GrandExchange.collect();
            totalItemsSold++;
            sellMediumDelay();
            return 300;
        }

        long waitTime = System.currentTimeMillis() - saleWaitStartTime;
        updateStatus("Waiting... (" + (waitTime / 1000) + "s)");

        if (random.nextInt(100) < 3) {
            maybeDoRandomAction();
        }

        if (waitTime > SALE_WAIT_TIMEOUT) {
            logActivity("Timeout, cancelling...");

            if (GrandExchange.isReadyToCollect()) {
                GrandExchange.collect();
                sellSmallDelay();
            }

            for (int i = 0; i < 8; i++) {
                if (GrandExchange.slotContainsItem(i)) {
                    GrandExchange.cancelOffer(i);
                    tinyDelay();
                }
            }

            sellSmallDelay();

            if (GrandExchange.isReadyToCollect()) {
                GrandExchange.collect();
                sellSmallDelay();
            }

            GrandExchange.close();
            Sleep.sleepUntil(() -> !GrandExchange.isOpen(), 2000);
            sellSmallDelay();

            Bank.open();
            Sleep.sleepUntil(Bank::isOpen, 4000);

            if (Bank.isOpen()) {
                List<Item> invItems = Inventory.all();
                for (int i = 0; i < invItems.size(); i++) {
                    Item invItem = invItems.get(i);
                    if (invItem != null && invItem.getId() != 995) {
                        final int id = invItem.getId();
                        final String name = invItem.getName();
                        final int amt = invItem.getAmount();

                        if (retriedItemIds.contains(id) || isRetryRound) {
                            logActivity("UNSOLD: " + name);
                            totalItemsUnsold++;

                            for (BankItemInfo bi : allBankItems) {
                                if (bi.itemId == id) {
                                    itemsFailedFinal.add(new BankItemInfo(bi.itemId, bi.name, amt, bi.price));
                                    break;
                                }
                            }
                        } else {
                            for (BankItemInfo bi : allBankItems) {
                                if (bi.itemId == id) {
                                    if (!containsItem(itemsToRetry, bi.itemId)) {
                                        itemsToRetry.add(new BankItemInfo(bi.itemId, bi.name, amt, bi.price));
                                        logActivity("Retry later: " + bi.name);
                                    }
                                    break;
                                }
                            }
                        }
                    }
                }

                Bank.depositAllItems();
                sellSmallDelay();
                Bank.close();
                Sleep.sleepUntil(() -> !Bank.isOpen(), 2000);
            }

            updateLiveStats();
            currentPhase = Phase.WITHDRAWING;
            return 300;
        }

        return 1500 + random.nextInt(1000);
    }

    private boolean containsItem(List<BankItemInfo> list, int itemId) {
        for (BankItemInfo item : list) {
            if (item.itemId == itemId) return true;
        }
        return false;
    }

    private boolean sellItemWithDiscount(int itemId, String itemName, int quantity) {
        int emptySlot = findEmptyGESlot();
        if (emptySlot == -1) return false;

        if (!GrandExchange.openSellScreen(emptySlot)) return false;

        sellSmallDelay();

        Item item = Inventory.get(itemId);
        if (item == null) {
            GrandExchange.goBack();
            return false;
        }

        // Use FAST mouse to move to item
        if (item.getDestination() != null) {
            Rectangle itemBounds = item.getDestination().getBoundingBox();
            if (itemBounds != null) {
                int targetX = itemBounds.x + 3 + random.nextInt(Math.max(1, itemBounds.width - 6));
                int targetY = itemBounds.y + 3 + random.nextInt(Math.max(1, itemBounds.height - 6));
                fastMouseMove(new Point(targetX, targetY));
                tinyDelay();
            }
        }

        item.interact();
        sellMediumDelay();

        // Wait for item to appear in GE sell screen
        Sleep.sleepUntil(() -> GrandExchange.getCurrentChosenItem() != null, 2000);

        // Check if item was accepted by GE (untradeable items won't show)
        if (GrandExchange.getCurrentChosenItem() == null) {
            // Item is likely untradeable - bank it and don't retry
            logActivity("UNTRADEABLE: " + itemName + " - banking");

            GrandExchange.goBack();
            sellSmallDelay();

            GrandExchange.close();
            Sleep.sleepUntil(() -> !GrandExchange.isOpen(), 2000);
            sellSmallDelay();

            Bank.open();
            Sleep.sleepUntil(Bank::isOpen, 3000);
            if (Bank.isOpen()) {
                Bank.depositAll(itemId);
                tinyDelay();
                Bank.close();
                Sleep.sleepUntil(() -> !Bank.isOpen(), 2000);
            }

            // Add to failed list so it won't be retried
            itemsFailedFinal.add(new BankItemInfo(itemId, itemName, quantity, 0));
            totalItemsFailedToSell++;

            return false;
        }

        sellSmallDelay();

        int gePrice = GrandExchange.getCurrentPrice();
        int estPrice = priceCache.getOrDefault(itemId, priceCache.getOrDefault(itemId - 1, 0));

        logActivity("GE: " + formatGold(gePrice) + " | Est: " + formatGold(estPrice));

        // NEW: Simple price protection check
        if (shouldSkipItem(estPrice, gePrice)) {
            totalItemsSkippedPrice++;

            GrandExchange.goBack();
            sellSmallDelay();

            GrandExchange.close();
            Sleep.sleepUntil(() -> !GrandExchange.isOpen(), 2000);
            sellSmallDelay();

            Bank.open();
            Sleep.sleepUntil(Bank::isOpen, 3000);
            if (Bank.isOpen()) {
                Bank.depositAll(itemId);
                tinyDelay();
                Bank.close();
                Sleep.sleepUntil(() -> !Bank.isOpen(), 2000);
            }

            itemsSkippedPrice.add(new BankItemInfo(itemId, itemName, quantity, estPrice));
            updateLiveStats();
            return false;
        }

        // Click -5% button with FAST mouse
        if (discountClicks > 0) {
            // Random chance (10-70%) to NOT move mouse between clicks (like spam clicking same spot)
            int noMoveChance = 10 + random.nextInt(61);

            for (int i = 0; i < discountClicks; i++) {
                WidgetChild btn = Widgets.get(465, 26, 10);
                if (btn != null && btn.isVisible()) {
                    // Only move mouse on first click OR if we roll to move
                    if (i == 0 || random.nextInt(100) >= noMoveChance) {
                        Rectangle bounds = btn.getRectangle();
                        if (bounds != null) {
                            int targetX = bounds.x + 3 + random.nextInt(Math.max(1, bounds.width - 6));
                            int targetY = bounds.y + 2 + random.nextInt(Math.max(1, bounds.height - 4));
                            fastMouseMove(new Point(targetX, targetY));
                            tinyDelay();
                        }
                    }

                    btn.interact();

                    if (i < discountClicks - 1) {
                        int clickDelay;
                        int r = random.nextInt(100);

                        if (r < 50) {
                            // 50% → 180-250ms
                            clickDelay = 180 + random.nextInt(70);
                        } else if (r < 80) {
                            // 30% → 250-330ms
                            clickDelay = 250 + random.nextInt(80);
                        } else {
                            // 20% → 333-370ms
                            clickDelay = 333 + random.nextInt(37);
                        }

                        Sleep.sleep(clickDelay);
                    }
                }
            }
            sellSmallDelay();
        }

        // Confirm with FAST mouse
        WidgetChild confirmBtn = Widgets.get(465, 27);
        if (confirmBtn != null && confirmBtn.isVisible()) {
            Rectangle bounds = confirmBtn.getRectangle();
            if (bounds != null) {
                int targetX = bounds.x + 5 + random.nextInt(Math.max(1, bounds.width - 10));
                int targetY = bounds.y + 3 + random.nextInt(Math.max(1, bounds.height - 6));
                fastMouseMove(new Point(targetX, targetY));
                tinyDelay();
            }
        }

        // Get final price before confirming (after -5% clicks)
        int finalPrice = GrandExchange.getCurrentPrice();

        if (GrandExchange.confirm()) {
            // Track GP made
            long gpFromSale = (long) finalPrice * quantity;
            totalGPMade += gpFromSale;

            sellSmallDelay();
            return true;
        } else {
            GrandExchange.goBack();
            return false;
        }
    }

    private int findEmptyGESlot() {
        for (int i = 0; i < 8; i++) {
            if (!GrandExchange.slotContainsItem(i)) return i;
        }
        return -1;
    }

    private int handleCollecting() {
        updateLiveStats();

        if (!GrandExchange.isOpen()) {
            NPC clerk = NPCs.closest("Grand Exchange Clerk");
            if (clerk != null) {
                clerk.interact("Exchange");
                Sleep.sleepUntil(GrandExchange::isOpen, 4000);
            }
            return 800;
        }

        if (GrandExchange.isReadyToCollect()) {
            GrandExchange.collect();
            totalItemsSold++;
            sellMediumDelay();
            return 300;
        }

        boolean hasActive = false;
        for (int i = 0; i < 8; i++) {
            if (GrandExchange.slotContainsItem(i)) {
                hasActive = true;
                break;
            }
        }

        if (hasActive) {
            long waitTime = System.currentTimeMillis() - collectWaitStartTime;

            if (waitTime > COLLECT_WAIT_TIMEOUT) {
                GrandExchange.collect();
                sellSmallDelay();

                currentPhase = Phase.FINISHED;
                finishSelling();
                return 1000;
            }

            updateStatus("Final wait... (" + (waitTime / 1000) + "s)");
            return 1500 + random.nextInt(1000);
        }

        // Check for retry
        if (!itemsToRetry.isEmpty() && !isRetryRound) {
            logActivity("=== RETRY: " + itemsToRetry.size() + " items ===");
            isRetryRound = true;

            for (BankItemInfo item : itemsToRetry) {
                retriedItemIds.add(item.itemId);
            }

            itemsToSell.clear();
            itemsToSell.addAll(itemsToRetry);
            itemsToRetry.clear();
            currentWithdrawIndex = 0;
            currentPhase = Phase.WITHDRAWING;

            if (GrandExchange.isOpen()) {
                GrandExchange.close();
                Sleep.sleepUntil(() -> !GrandExchange.isOpen(), 2000);
            }
            return 300;
        }

        currentPhase = Phase.FINISHED;
        finishSelling();
        return 1000;
    }

    private void finishSelling() {
        long duration = (System.currentTimeMillis() - startTime) / 1000;

        logActivity("===========================================");
        logActivity("DONE! " + formatDuration(duration));
        logActivity("Sold: " + totalOffersCreated + " | Skip: " + totalItemsSkippedPrice +
                " | Fail: " + totalItemsFailedToSell + " | Unsold: " + totalItemsUnsold);
        logActivity("===========================================");

        if (!itemsFailedFinal.isEmpty()) {
            logActivity("Unsold items:");
            for (BankItemInfo item : itemsFailedFinal) {
                logActivity("  - " + item.name + " x" + item.quantity);
            }
        }

        updateStatus("Done! Sold: " + totalOffersCreated);
        updateLiveStats();
        setUIEnabled(true);

        currentPhase = Phase.ITEM_SELECTION;
        bankDataLoaded = false;
        selectedItemIds.clear();

        SwingUtilities.invokeLater(() -> {
            JOptionPane.showMessageDialog(mainFrame,
                    "Done!\n\n" +
                            "Time: " + formatDuration(duration) + "\n" +
                            "Sold: " + totalOffersCreated + "\n" +
                            "Skipped: " + totalItemsSkippedPrice + "\n" +
                            "Unsold: " + totalItemsUnsold,
                    "Complete", JOptionPane.INFORMATION_MESSAGE);
        });
    }

    private String formatDuration(long sec) {
        return (sec / 60) + "m " + (sec % 60) + "s";
    }

    private int getEmptyGESlots() {
        int empty = 0;
        for (int i = 0; i < 8; i++) {
            if (!GrandExchange.slotContainsItem(i)) empty++;
        }
        return empty;
    }

    @Override
    public void onExit() {
        if (mainFrame != null) {
            SwingUtilities.invokeLater(() -> mainFrame.dispose());
        }
    }

    @Override
    public void onPaint(Graphics g) {
        if (!scriptRunning) return;

        Graphics2D g2d = (Graphics2D) g;
        g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        // Calculate runtime
        long runTime = System.currentTimeMillis() - startTime;
        long seconds = (runTime / 1000) % 60;
        long minutes = (runTime / 60000) % 60;
        long hours = runTime / 3600000;
        String timeStr = String.format("%02d:%02d:%02d", hours, minutes, seconds);

        // Background box
        int x = 10;
        int y = 10;
        int width = 180;
        int height = 95;

        g2d.setColor(new Color(0, 0, 0, 180));
        g2d.fillRoundRect(x, y, width, height, 10, 10);

        g2d.setColor(new Color(255, 215, 0));
        g2d.drawRoundRect(x, y, width, height, 10, 10);

        // Title
        g2d.setFont(new Font("Arial", Font.BOLD, 12));
        g2d.setColor(new Color(255, 215, 0));
        g2d.drawString("GE Auto Seller v3.8", x + 10, y + 18);

        // Stats
        g2d.setFont(new Font("Arial", Font.PLAIN, 11));
        g2d.setColor(Color.WHITE);

        g2d.drawString("Time: " + timeStr, x + 10, y + 36);
        g2d.drawString("Sold: " + totalOffersCreated + " items", x + 10, y + 52);
        g2d.drawString("GP: " + formatGold(totalGPMade), x + 10, y + 68);
        g2d.drawString("Skip: " + totalItemsSkippedPrice + " | Fail: " + totalItemsFailedToSell, x + 10, y + 84);
    }

    private String formatGold(long v) {
        if (v >= 1_000_000_000) return String.format("%.1fB", v / 1_000_000_000.0);
        if (v >= 1_000_000) return String.format("%.1fM", v / 1_000_000.0);
        if (v >= 1_000) return String.format("%.1fK", v / 1_000.0);
        return v + "gp";
    }

    private String formatNumber(int v) {
        return NumberFormat.getInstance().format(v);
    }

    private static class BankItemInfo {
        int itemId;
        String name;
        int quantity;
        int price;

        BankItemInfo(int id, String n, int q, int p) {
            itemId = id;
            name = n;
            quantity = q;
            price = p;
        }

        long getTotalValue() {
            return price > 0 ? (long) price * quantity : 0;
        }
    }
}