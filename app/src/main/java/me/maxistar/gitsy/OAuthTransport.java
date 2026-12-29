package me.maxistar.gitsy;

import java.io.IOException;
import java.net.Proxy;
import java.net.URL;
import org.eclipse.jgit.transport.TransportHttp;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.eclipse.jgit.transport.http.HttpConnection;
import org.eclipse.jgit.transport.http.JDKHttpConnectionFactory;

final class OAuthTransport extends JDKHttpConnectionFactory {
    private final String base;

    OAuthTransport(String base) {
        this.base = base;
    }

    private void check(URL target) throws IOException {
        String address = target.toExternalForm();
        if (!address.equals(base + "/info/refs?service=git-upload-pack")
                && !address.equals(base + "/info/refs?service=git-receive-pack")
                && !address.equals(base + "/git-upload-pack")
                && !address.equals(base + "/git-receive-pack")) {
            throw new IOException("Unexpected Git destination");
        }
    }

    @Override public HttpConnection create(URL url, Proxy proxy) throws IOException {
        check(url);
        return super.create(url, proxy);
    }

    @Override public HttpConnection create(URL url) throws IOException {
        check(url);
        return super.create(url);
    }

    static GitTransportAuthentication create(OAuthClient client, ProjectModel project) throws Exception {
        String account = project.oauthAccount;
        String address = project.getRepoUrl();
        if (!OAuthDestination.valid(account, project.repositoryId, address)) throw new IOException();
        String token = client.access(account);
        client.verifyRepository(project, token);
        String user = account.startsWith("github:") ? "x-access-token" : "oauth2";
        return new GitTransportAuthentication(new UsernamePasswordCredentialsProvider(user, token),
                transport -> {
                    if (!(transport instanceof TransportHttp) || !address.equals(transport.getURI().toPrivateString())) {
                        throw new IllegalArgumentException("Unexpected Git destination");
                    }
                    ((TransportHttp) transport).setHttpConnectionFactory(new OAuthTransport(address));
                }, null);
    }
}
