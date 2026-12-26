package de.komoot.photon;

import de.komoot.photon.analyzer.config.AnalyzerConfig;
import de.komoot.photon.analyzer.normalization.Normalizer;
import de.komoot.photon.config.PhotonDBConfig;
import de.komoot.photon.config.PhotonDBLayoutConfig;
import de.komoot.photon.opensearch.OpenSearchResult;
import de.komoot.photon.opensearch.PhotonIndex;
import de.komoot.photon.searcher.PhotonResult;
import org.codelibs.opensearch.runner.OpenSearchRunner;
import org.opensearch.client.opensearch.core.search.Hit;
import org.opensearch.client.opensearch.indices.analyze.AnalyzeToken;

import java.io.IOException;
import java.util.List;
import java.util.stream.Collectors;

public class TestServer {
    public static final String TEST_CLUSTER_NAME = "photon-test";

    private final OpenSearchRunner runner;
    private final Server testServer;

    public TestServer(String mainDirectory, String clusterName) throws IOException {
        runner = new OpenSearchRunner();
        runner.onBuild((number, settingsBuilder) -> {
            settingsBuilder.put("http.cors.enabled", true);
            settingsBuilder.put("http.cors.allow-origin", "*");
            settingsBuilder.put("discovery.type", "single-node");
            settingsBuilder.putList("discovery.seed_hosts", "127.0.0.1:9201");
            settingsBuilder.put("logger.org.opensearch.cluster.metadata", "TRACE");
            settingsBuilder.put("cluster.search.request.slowlog.level", "TRACE");
            settingsBuilder.put("cluster.search.request.slowlog.threshold.warn", "0ms");
            settingsBuilder.put("cluster.search.request.slowlog.threshold.info", "0ms");
            settingsBuilder.put("cluster.search.request.slowlog.threshold.debug", "0ms");
            settingsBuilder.put("cluster.search.request.slowlog.threshold.trace", "0ms");

        }).build(OpenSearchRunner.newConfigs()
                .basePath(mainDirectory)
                .clusterName(clusterName)
                .numOfNode(1)
                .baseHttpPort(9200));

        // wait for yellow status
        runner.ensureYellow();

        var config = new PhotonDBConfig(mainDirectory, clusterName, List.of("127.0.0.1:" + runner.node().settings().get("http.port")));

        testServer = new Server(config, true);
    }

    public void reloadDBProperties(DatabaseProperties dbProperties) throws IOException {
        var lConf = new PhotonDBLayoutConfig();
        reloadDBProperties(dbProperties, lConf.getNormalizationFilters());
    }

    public void reloadDBProperties(DatabaseProperties dbProperties, List<String> normalizationFilters) throws IOException {
        testServer.recreateIndex(dbProperties, normalizationFilters);
        testServer.refreshIndexes();

    }

    public Importer createImporter(DatabaseProperties dbProperties, AnalyzerConfig config) {
        // Don't tune refresh_interval,
        // or the explicit refresh() calls would no-op against refresh_interval=-1.
        return testServer.createImporter(dbProperties, config, 1, false);
    }

    public Updater createUpdater(DatabaseProperties dbProperties, AnalyzerConfig config) {
        return testServer.createUpdater(dbProperties, config);
    }

    public void stopTestServer() {
        testServer.shutdown();
        try {
            runner.close();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        runner.clean();
    }

    public Server getServer() {
        return testServer;
    }

    public long getQueryCount() {
        return runner.node().client().admin().indices().prepareStats().clear().setSearch(true)
                .get().getTotal().getSearch().getTotal().getQueryCount();
    }

    public String getHttpPort() {
        return runner.node().settings().get("http.port");
    }

    public void refreshTestServer() {
        try {
            testServer.refreshIndexes();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    public PhotonResult getByID(String id) {
        try {
            final var response = testServer.getClient().get(fn -> fn
                    .index(PhotonIndex.NAME)
                    .id(id), OpenSearchResult.class);

            return response.found() ? response.source() : null;
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    public List<String> analyze(String analyzer, String text) {
        try {
            var response = testServer.getClient().indices().analyze(a -> a
                    .index(PhotonIndex.NAME)
                    .analyzer(analyzer)
                    .text(text));
            return response.tokens().stream().map(AnalyzeToken::token).collect(Collectors.toList());
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    public List<PhotonResult> getAll() {
        try {
            final var response = testServer.getClient().search(s -> s.size(1000), OpenSearchResult.class);

            return response.hits().hits()
                    .stream().map(Hit::source)
                    .collect(Collectors.toList());
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
