package org.jenkinsci.plugins.maven_artifact_choicelistprovider.artifactory;

import com.google.gson.Gson;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import javax.ws.rs.client.WebTarget;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.MultivaluedMap;
import org.apache.commons.lang3.StringUtils;
import org.jenkinsci.plugins.maven_artifact_choicelistprovider.AbstractRESTfulVersionReader;
import org.jenkinsci.plugins.maven_artifact_choicelistprovider.IVersionReader2;
import org.jenkinsci.plugins.maven_artifact_choicelistprovider.ValidAndInvalidClassifier;
import org.jenkinsci.plugins.maven_artifact_choicelistprovider.VersionReaderException;
import org.jenkinsci.plugins.maven_artifact_choicelistprovider.artifactory.model.ArtifactoryResultEntryModel;
import org.jenkinsci.plugins.maven_artifact_choicelistprovider.artifactory.model.ArtifactoryResultModel;

/**
 *
 * Class utilizes the RESTful Search API from jFrog Artifactory to search for
 * items. <br>
 * <a href="https://www.jfrog.com/confluence/display/RTF/Artifactory+REST+API">Documentation</a>
 * Test on CLI
 * curl -u "email:token" "https://artifactory.company.com/artifactory/api/search/gavc?repos=maven-releases-hosted&a=artifactId&packaging=zip&specific=true"
 *
 * @author stephan.watermeyer, Diebold Nixdorf
 */
public class ArtifactoryGAVCSearchService extends AbstractRESTfulVersionReader implements IVersionReader2 {

    private static final Logger LOGGER = Logger.getLogger(ArtifactoryGAVCSearchService.class.getName());

    /**
     * Default Read Timeout when connecting to the Repository Service
     */
    private static final int ARTIFACTORY_SERVICE_READ_TIMEOUT = 15000;

    public ArtifactoryGAVCSearchService(String pURL) {
        super(pURL);
    }

    private static final String SEARCH_SERVICE = "artifactory/api/search/gavc";

    @Override
    public String getRESTfulServiceEndpoint() {
        return SEARCH_SERVICE;
    }

    @Override
    public Set<String> callService(
            String pRepositoryIdList,
            String pGroupId,
            String pArtifactId,
            String pPackaging,
            ValidAndInvalidClassifier pClassifier) {

        // repositoryIds can be a comma separated list
        final MultivaluedMap<String, String> requestParams = new ArtifactoryGAVCRESTfulParameterBuilder()
                .create(pRepositoryIdList, pGroupId, pArtifactId, pClassifier, true);

        return this.callService(requestParams, pClassifier, pPackaging);
    }

    protected Set<String> callService(
            MultivaluedMap<String, String> requestParams, ValidAndInvalidClassifier pClassifier, String pPackaging) {

        Set<String> retVal = new LinkedHashSet<>();
        LOGGER.info("call artifactory service");

        WebTarget theInstance = getInstance();
        for (Map.Entry<String, List<String>> entries : requestParams.entrySet()) {
            theInstance =
                    theInstance.queryParam(entries.getKey(), entries.getValue().toArray());
            if (LOGGER.isLoggable(Level.FINE)) {
                LOGGER.fine("query param: " + entries.getKey() + " = " + entries.getValue());
            }
        }

        final String plainResult =
                theInstance.request(MediaType.APPLICATION_JSON).get(String.class);

        if (LOGGER.isLoggable(Level.FINE)) {
            LOGGER.fine("plain response from Artifactory service: " + plainResult);
        }

        if (plainResult == null) {
            LOGGER.info("response from Artifactory service is NULL.");
        } else {
            LOGGER.info("parse result from artifactory service to JSON");

            retVal = parseResult(plainResult, pPackaging, pClassifier);
        }

        return retVal;
    }

    Set<String> parseResult(final String pContent, final String pPackaging, ValidAndInvalidClassifier pClassifier) {
        final Set<String> retVal = new LinkedHashSet<>();
        try {
            final ArtifactoryResultModel fromJson = new Gson().fromJson(pContent, ArtifactoryResultModel.class);
            for (ArtifactoryResultEntryModel current : fromJson.getResults()) {

                // Some logging
                LOGGER.log(Level.FINER, "pPackaging: " + pPackaging);
                LOGGER.log(Level.FINER, "valid classifier: " + pClassifier.getValid());
                LOGGER.log(Level.FINER, "invalid classifier: " + pClassifier.getInvalid());
                // As the Artifactory Service is not able to filter on packaging level, we do it in the code.
                if (validatePackaging(current, pPackaging)) {
                    if (validateClassifier(current, pClassifier)) {
                        LOGGER.log(Level.FINER, "packaging and classifier is good: " + current);
                        retVal.add(current.getDownloadUri());
                    } else {
                        LOGGER.log(Level.FINER, "classifier is invalid: " + current);
                    }
                } else {
                    LOGGER.log(Level.FINER, "packaging is invalid: " + current);
                }
            }
        } catch (Exception e) {
            LOGGER.log(Level.WARNING, "failed to parse JSON returned from ArtifactoryService: '" + pContent + "'", e);
        }
        return retVal;
    }

    boolean validateClassifier(ArtifactoryResultEntryModel current, ValidAndInvalidClassifier pClassifier) {
        if (pClassifier == null) {
            return true;
        }

        final boolean retVal;

        // Accept it, if the classifier is in the valid list of classifier
        if (pClassifier.getValid().contains(current.getClassifier())) {
            retVal = true;
        } else if (pClassifier.getInvalid().contains(current.getClassifier())) {
            retVal = false;
        } else {
            // by default we accept the item in the list.
            LOGGER.log(Level.FINER, "default classifier acceptance: " + current);
            return true;
        }

        return retVal;
    }

    protected boolean validatePackaging(final ArtifactoryResultEntryModel current, String pRequestedPackaging) {
        if (StringUtils.isEmpty(pRequestedPackaging.trim())) {
            return true;
        }

        // in case the packaging is not empty, the equals has to check the given package
        return pRequestedPackaging.equalsIgnoreCase(current.getExt());
    }

    /**
     * Our Artifactory is slow. We extend the default timeout.
     */
    protected int getTimeout() {
        return ARTIFACTORY_SERVICE_READ_TIMEOUT;
    }

    @Override
    public List<String> retrieveVersions(MultivaluedMap<String, String> pParams) throws VersionReaderException {
        Set<String> callService = this.callService(pParams, null, null);
        return callService.stream().collect(Collectors.toList());
    }

    @Override
    public List<String> retrieveVersions(MultivaluedMap<String, String> pParams, ValidAndInvalidClassifier pClassifier)
            throws VersionReaderException {
        Set<String> callService = this.callService(pParams, pClassifier, null);
        return callService.stream().collect(Collectors.toList());
    }
}
