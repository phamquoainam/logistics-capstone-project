import com.google.ortools.Loader;
import com.google.ortools.constraintsolver.*;
import com.google.protobuf.Duration;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

// TEST only. No service configuration, location data, network or database.
public final class Rq4 {
    static final int NODES = 81, DEPOT = 40, MAX_STOPS = 50;
    static final long LIMIT_MS = 2_000;
    static final int REPEATS = 7, WARMUP = 2;
    static final String[] METHODS = {"original", "nearest", "ortools"};
    record Stop(int node, int load, int open, int close, int service) {}
    record Edge(long meters, long seconds) {}
    record Case(String id, Stop[] stops, Edge[][] matrix, int capacity) {
        int size() { return stops.length - 1; }
    }
    record Plan(String status, int[] order) {}
    record Result(String reason, long meters, long drive, long elapsed) {}

    // Directed shortest paths by distance, ties by time on that very path.
    // Null remains unreachable. A missing direct road can have a genuine detour.
    static Edge[][] paths(List<String> roads) {
        Edge[][] graph = new Edge[NODES][NODES];
        for (int i = 0; i < NODES; i++) graph[i][i] = new Edge(0, 0);
        for (String row : roads) {
            int[] v = Arrays.stream(row.split(",")).mapToInt(Integer::parseInt).toArray();
            if (v.length != 4 || graph[v[0]][v[1]] != null || v[2] <= 0 || v[3] <= 0)
                throw new IllegalArgumentException(row);
            graph[v[0]][v[1]] = new Edge(v[2], v[3]);
        }
        for (int k = 0; k < NODES; k++) for (int i = 0; i < NODES; i++) {
            Edge a = graph[i][k];
            if (a == null) continue;
            for (int j = 0; j < NODES; j++) {
                Edge b = graph[k][j], prev = graph[i][j];
                if (b == null) continue;
                long d = a.meters + b.meters, t = a.seconds + b.seconds;
                if (prev == null || d < prev.meters || d == prev.meters && t < prev.seconds)
                    graph[i][j] = new Edge(d, t);
            }
        }
        return graph;
    }

    static List<Case> load(Path data) throws IOException {
        var graph = paths(Files.readAllLines(data.resolve("roads.csv")).stream().skip(1).toList());
        var groups = new LinkedHashMap<String, List<Stop>>();
        for (String line : Files.readAllLines(data.resolve("tasks.csv")).stream().skip(1).toList()) {
            var col = line.split(",");
            var list = groups.computeIfAbsent(col[0], ignored -> new ArrayList<>());
            if (Integer.parseInt(col[1]) != list.size()) throw new IllegalArgumentException("stop order");
            list.add(new Stop(Integer.parseInt(col[2]), Integer.parseInt(col[3]), Integer.parseInt(col[4]),
                    Integer.parseInt(col[5]), Integer.parseInt(col[6])));
        }
        var cases = new ArrayList<Case>();
        groups.forEach((id, list) -> {
            var stops = list.toArray(Stop[]::new);
            if (stops[0].node != DEPOT || list.stream().map(Stop::node).distinct().count() != stops.length)
                throw new IllegalArgumentException("depot or duplicate");
            var matrix = new Edge[stops.length][stops.length];
            for (int i = 0; i < stops.length; i++) for (int j = 0; j < stops.length; j++)
                matrix[i][j] = graph[stops[i].node][stops[j].node];
            cases.add(new Case(id, stops, matrix, 4 * (stops.length - 1)));
        });
        return cases;
    }

    static String blocked(Case c) {
        if (c.size() < 1 || c.size() > MAX_STOPS) return "STOP_LIMIT";
        if (Arrays.stream(c.stops).mapToInt(Stop::load).sum() > c.capacity) return "INFEASIBLE_CAPACITY";
        for (int i = 1; i <= c.size(); i++) {
            if (c.matrix[0][i] == null || c.matrix[i][0] == null) return "MISSING_PATH";
            if (c.stops[i].open > c.stops[i].close)
                return "INFEASIBLE_WINDOW";
        }
        return null;
    }

    // Every method goes through this independent forward simulation, including the return leg.
    static Result evaluate(Case c, int[] order) {
        long m = 0, t = 0, drive = 0;
        int last = 0, load = 0;
        boolean[] seen = new boolean[c.size()+1];
        if (order.length != c.size()) return new Result("STOP_SET", 0, 0, 0);
        String reason = "VALID";
        for (int i = 0; i <= order.length; i++) {
            int j = i == order.length ? 0 : order[i];
            if (j < 0 || j > c.size() || seen[j] || (j == 0 && i < order.length))
                return new Result("STOP_SET", 0, 0, 0);
            seen[j] = true;
            Edge edge = c.matrix[last][j];
            if (edge == null) return new Result("MISSING_PATH", 0, 0, 0);
            m += edge.meters;
            drive += edge.seconds;
            Stop job = c.stops[j];
            t = Math.max(t + edge.seconds, job.open);
            if (t > job.close) reason = "LATE";
            load += job.load;
            if (load > c.capacity) return new Result("OVERLOAD", 0, 0, 0);
            t += job.service;
            last = j;
        }
        return new Result(reason, m, drive, t);
    }

    static Plan nearest(Case c) {
        int[] order = new int[c.size()];
        boolean[] seen = new boolean[c.size()+1];
        int from = 0;
        for (int k = 0; k < order.length; k++) {
            int best = -1;
            for (int j = 1; j <= c.size(); j++) {
                Edge leg = c.matrix[from][j];
                if (!seen[j] && leg != null && (best < 0 || leg.meters < c.matrix[from][best].meters)) best = j;
            }
            if (best < 0) return new Plan("MISSING_PATH", null);
            order[k] = from = best;
            seen[best] = true;
        }
        return new Plan("CANDIDATE", order);
    }

    static Plan solve(Case c, long limitMs) {
        int n = c.size() + 1;
        var manager = new RoutingIndexManager(n, 1, 0);
        var model = new RoutingModel(manager);
        try {
            long[][] distance = new long[n][n], time = new long[n][n], load = new long[n][n];
            for (int i = 0; i < n; i++) for (int j = 0; j < n; j++) {
                Edge leg = c.matrix[i][j];
                if (leg == null) {
                    model.nextVar(i == 0 ? model.start(0) : manager.nodeToIndex(i))
                            .removeValue(j == 0 ? model.end(0) : manager.nodeToIndex(j));
                    continue;
                }
                distance[i][j] = leg.meters;
                time[i][j] = leg.seconds + c.stops[i].service;
                load[i][j] = c.stops[i].load;
            }
            model.setArcCostEvaluatorOfAllVehicles(model.registerTransitMatrix(distance));
            model.addDimension(model.registerTransitMatrix(load), 0, c.capacity, true, "Load");
            int horizon = c.stops[0].close;
            model.addDimension(model.registerTransitMatrix(time), horizon, horizon, true, "Time");
            var clock = model.getMutableDimension("Time");
            for (int i = 1; i < n; i++)
                clock.cumulVar(manager.nodeToIndex(i)).setRange(c.stops[i].open, c.stops[i].close);
            var params = com.google.ortools.constraintsolver.main.defaultRoutingSearchParameters().toBuilder()
                    .setFirstSolutionStrategy(FirstSolutionStrategy.Value.PATH_CHEAPEST_ARC)
                    .setLocalSearchMetaheuristic(LocalSearchMetaheuristic.Value.GREEDY_DESCENT)
                    .setTimeLimit(Duration.newBuilder().setSeconds(limitMs / 1000)
                            .setNanos((int)(limitMs % 1000) * 1_000_000)).build();
            var answer = model.solveWithParameters(params);
            String status = model.status().name();
            if (answer == null) return new Plan(status, null);
            int[] order = new int[n - 1];
            long index = model.start(0);
            for (int i = 0; i < order.length; i++) {
                index = answer.value(model.nextVar(index));
                if (model.isEnd(index)) throw new AssertionError("short route");
                order[i] = manager.indexToNode(index);
            }
            if (!model.isEnd(answer.value(model.nextVar(index)))) throw new AssertionError("long route");
            return new Plan(status, order);
        } finally {
            model.delete();
            manager.delete();
        }
    }

    static Plan propose(Case c, String method) {
        String reason = blocked(c);
        if (reason != null) return new Plan(reason, null);
        return switch (method) {
            case "original" -> new Plan("CANDIDATE", IntStream.rangeClosed(1, c.size()).toArray());
            case "nearest" -> nearest(c);
            case "ortools" -> solve(c, LIMIT_MS);
            default -> throw new IllegalArgumentException(method);
        };
    }

    static void require(boolean value) {
        if (!value) throw new AssertionError();
    }

    static void check() {
        var graph = paths(List.of("0,1,1,2","0,2,5,4","1,2,1,2","1,0,3,2","2,0,1,2","2,1,4,3"));
        require(graph[0][2].equals(new Edge(2,4)) && graph[2][0].meters == 1 && graph[0][3] == null);
        Stop[] stops = {new Stop(0,0,0,100,0),new Stop(1,1,10,20,5),new Stop(2,1,0,17,3)};
        var c = new Case("smoke", stops, graph, 2);
        require(evaluate(c, solve(c, LIMIT_MS).order).equals(new Result("VALID",3,6,22)));
        require(evaluate(c, new int[]{1,1}).reason.equals("STOP_SET"));
        require(evaluate(c, new int[]{2}).reason.equals("STOP_SET"));
        require(evaluate(c, new int[]{1,0}).reason.equals("STOP_SET"));
        require(blocked(new Case("load", stops, graph, 1)).equals("INFEASIBLE_CAPACITY"));
        require(blocked(new Case("limit", new Stop[52], graph, 2)).equals("STOP_LIMIT"));
        graph[1][2] = null;
        require(evaluate(c, new int[]{1,2}).reason.equals("MISSING_PATH"));
        require(Arrays.equals(solve(c,LIMIT_MS).order, new int[]{2,1}));
        graph[1][2] = new Edge(1,3);
        require(evaluate(c, new int[]{1,2}).reason.equals("LATE"));
        stops[2] = new Stop(2,1,0,1,3);
        require(solve(c,LIMIT_MS).order == null);
        graph[2][0] = null;
        require(blocked(c).equals("MISSING_PATH"));
        System.out.println("JNI, direction, missing arcs, exact stops, capacity, waiting and deadlines OK");
    }

    public static void main(String[] args) throws IOException {
        Loader.loadNativeLibraries();
        if (args[0].equals("check")) { check(); return; }
        int run = Integer.parseInt(args[0]);
        var cases = load(Path.of(args[1]));
        try (var out = Files.newBufferedWriter(Path.of(args[2]), StandardOpenOption.CREATE_NEW)) {
            out.write("run,case,round,method,status,reason,meters,drive_s,elapsed_s,compute_ns,order\n");
            for (int round = -WARMUP; round < REPEATS; round++) for (Case c : cases) {
                for (int k = 0; k < METHODS.length; k++) {
                    String method = METHODS[Math.floorMod(round + (run == 1 ? k : 1 - k), METHODS.length)];
                    long start = System.nanoTime();
                    Plan plan = propose(c, method);
                    Result result = plan.order == null ? null : evaluate(c, plan.order);
                    long ns = System.nanoTime() - start;
                    if (round < 0) continue;
                    String metrics = result == null ? plan.status + ",,," :
                            result.reason + "," + result.meters + "," + result.drive + "," + result.elapsed;
                    String sequence = plan.order == null ? "" :
                            Arrays.stream(plan.order).mapToObj(String::valueOf).collect(Collectors.joining(" "));
                    out.write(run + "," + c.id + "," + (round+1) + "," + method + "," + plan.status + ","
                            + metrics + "," + ns + "," + sequence + "\n");
                }
            }
        }
    }
}
