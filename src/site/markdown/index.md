<!---
 Licensed to the Apache Software Foundation (ASF) under one or more
 contributor license agreements.  See the NOTICE file distributed with
 this work for additional information regarding copyright ownership.
 The ASF licenses this file to You under the Apache License, Version 2.0
 (the "License"); you may not use this file except in compliance with
 the License.  You may obtain a copy of the License at

      http://www.apache.org/licenses/LICENSE-2.0

 Unless required by applicable law or agreed to in writing, software
 distributed under the License is distributed on an "AS IS" BASIS,
 WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 See the License for the specific language governing permissions and
 limitations under the License.
-->

# Maven Wrapper

The Maven Wrapper is an easy way to ensure a user of your Maven build has
everything necessary to run your Maven build.

_Why might this be necessary?_ Maven has been very stable for users, is
available on most systems, and is easy to procure. However, with many of the recent
changes in Maven it will be easier for users to have a fully encapsulated build
setup provided by the project. With the Maven Wrapper, this is very easy to do.

The easiest way to set up the Maven Wrapper for a project is to use the
[Maven Wrapper Plugin][1] with its provided `wrapper` goal. To add or update all
the necessary Maven Wrapper files to your project, execute the following command:

```bash
mvn wrapper:wrapper
```

Previously you instructed users to install a specific version of Apache Maven, put
it on the PATH, and then run the `mvn` command like the following:

```bash
mvn clean install
```

But now, with a Maven Wrapper setup, you can instruct users to run wrapper
scripts:

```bash
./mvnw clean install
```

or on Windows

```bash
mvnw.cmd clean install
```

A normal Maven build will be executed, with the one important change that if the
user doesn't have the version of Maven specified in
`.mvn/wrapper/maven-wrapper.properties` it will be downloaded for the user
first, installed, and then used.

Subsequent uses of `mvnw`/`mvnw.cmd` use the previously downloaded, specific
version as needed.

## Supported Systems

The wrapper should work on various operating systems including

* Linux (numerous versions, tested on Ubuntu and CentOS)
* OSX / macOS
* Windows (various newer versions)
* Solaris (10 and 11)
* BSD

A POSIX-compatible Bourne shell is required to run the wrapper script.

In terms of Apache Maven versions itself, the wrapper should work with any Maven
3.x version or later. It defaults to the release used when setting up the wrapper. We do NOT
support the deprecated, EOL'ed Maven 2.x.

By default, the `only-script` type is installed (see below).

## Verbose Mode

The wrapper supports a verbose mode in which it outputs further information. It
is activated by setting the `MVNW_VERBOSE` environment variable to `true`.

By default, it is off.

## Usage with or without Binary JAR

Both types use the same `mvnw`/`mvnw.cmd` scripts. On every run, they look for the
Maven distribution in `~/.m2/wrapper/dists` and, when it is there, run its own
`mvn`/`mvn.cmd` (or `mvnd`), so everything the Maven launcher supports works as with an
installed Maven (`MAVEN_OPTS`, `MAVEN_ARGS`, `.mvn/jvm.config`, `.mvn/maven.config`, ...).

Only the first run, which downloads and installs the distribution, differs. It is done by
a small Java program, the same for both types and on every OS: proxies, credentials,
checksums and unpacking behave the same everywhere (see [Using a Proxy](#using-a-proxy)),
with no need for wget, curl, unzip or sha256sum.

- `only-script` (the default) adds only the scripts. They carry the program as source
  code and compile it on the first run, which needs a JDK (`javac`), found via
  `JAVA_HOME` or the `PATH`.

  ```shell
  mvn wrapper:wrapper -Dtype=only-script
  ```

- `bin` adds the program pre-built, as the small binary file
  `.mvn/wrapper/maven-wrapper.jar`, so a JRE (`java`) is enough. Use it where builds run
  with a JRE, if your project may contain binary files.

  ```shell
  mvn wrapper:wrapper -Dtype=bin
  ```

The type is only a matter of whether `.mvn/wrapper/maven-wrapper.jar` exists: the scripts
use it when it is there. On Windows, `mvnw.cmd` needs PowerShell.

The `script` and `source` types, which downloaded `maven-wrapper.jar` with curl, wget,
PowerShell or a `MavenWrapperDownloader.java`, are not supported anymore: run
`mvn wrapper:wrapper -Dtype=only-script` (or `-Dtype=bin`) to replace them. The
properties `distributionBase`, `distributionPath`, `zipStoreBase`, `zipStorePath`,
`alwaysDownload` and `alwaysUnpack` and the `maven.properties` files that older `bin`
wrappers read are not supported anymore either: `mvnw` warns about the properties. Use
`MAVEN_USER_HOME` to move `~/.m2/wrapper`, and `.mvn/maven.config` or
`.mvn/jvm.config` for Maven properties.

Older `bin` wrappers also passed the `MAVEN_CONFIG` environment variable to Maven. It was
never supported by Maven itself, only inherited from the Takari wrapper this one
originates from, and it is not read anymore: set `MAVEN_ARGS` instead, which Maven
supports since 3.9.0. Check tools that set `MAVEN_CONFIG` for you, for example the
`withMaven` step of the Jenkins Pipeline Maven Integration.

If your Maven repository is password protected you can specify your username via
the environment variable `MVNW_USERNAME` and the password via the environment
variable `MVNW_PASSWORD`, or keep them in a `.netrc` file (see below).

## Using a Different Version of Maven

To switch the version of Maven used to build a project, you can initialize it
using:

```bash
mvn wrapper:wrapper -Dmaven=3.5.4
```

which works for any version including snapshots. Once you have a wrapper, you can
change its version by setting the `distributionUrl` in
`.mvn/wrapper/maven-wrapper.properties`, e.g.

```bash
distributionUrl=https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.5.4/apache-maven-3.5.4-bin.zip
```

A `distributionUrl` without a scheme is a file path, relative to `.mvn/wrapper/`. This
allows airtight setups, with the distribution committed to the project or on a shared
drive, with every wrapper type (`MVNW_REPOURL` does not apply to it):

```bash
distributionUrl=dist/apache-maven-3.5.4-bin.zip
```

The distribution can come from any `http`, `https` or `file` URL, e.g. a Maven
repository manager or a local web server, as long as it is a zip file. Its content may
sit in a base directory of any name (as `apache-maven-3.5.4/` or
`apache-maven-4.1.0-SNAPSHOT/` in a timestamped snapshot zip) or directly at the root
of the zip: the wrapper looks for the directory with `bin/mvn`.

For snapshot versions, you can use URLs like:

```bash
distributionUrl=https://repository.apache.org/content/repositories/snapshots/org/apache/maven/apache-maven/4.1.0-SNAPSHOT/apache-maven-4.1.0-20250710.120440-1-bin.zip
```

or, for the latest snapshot, the non-timestamped name:

```bash
distributionUrl=https://repository.apache.org/content/repositories/snapshots/org/apache/maven/apache-maven/4.1.0-SNAPSHOT/apache-maven-4.1.0-SNAPSHOT-bin.zip
```

The wrapper then reads the `maven-metadata.xml` of the snapshot directory to download
the latest timestamped file. Where there is no such metadata, e.g. on a plain web
server, it downloads the URL as it is. Like any distribution it is downloaded once:
to update it, delete it from `~/.m2/wrapper/dists`. Prefer timestamped URLs for
reproducible builds; `wrapper:lockdown` only locks those down.

## Using Maven Daemon

To use [Maven Daemon (`mvnd`)](https://maven.apache.org/tools/mvnd.html), generate
the wrapper and set `-Dmvnd` to the desired version:

```bash
mvn wrapper:wrapper -Dmvnd=1.0.3
```

The plugin records the Maven Daemon distribution URL in
`.mvn/wrapper/maven-wrapper.properties`. Run `./mvnw` or `mvnw.cmd` as usual. The
wrapper downloads and runs `mvnd` without a separate installation.

Checksum validation (`distributionSha256Sum`, `distributionSha512Sum`) is not supported for mvnd: the wrapper
downloads a platform specific zip instead of the `-bin.zip`. If `MVNW_REPOURL` is set, it
must point to a mirror of the Apache distribution area (the wrapper appends
`/maven/mvnd/...`), not to a Maven repository: mvnd is not published to Maven Central.

## Using Basic Authentication for Distribution Download

To download Maven from a location that requires Basic Authentication you have 2
options:

1. Set the environment variables `MVNW_USERNAME` and `MVNW_PASSWORD`

    or

2. add user and password to the distributionUrl like that:
`distributionUrl=https://username:password@<yourserver>/maven2/org/apache/maven/apache-maven/3.2.1/apache-maven-3.2.1-bin.zip`

    or

3. add a `machine <yourserver> login <username> password <password>` entry to the file
   the `NETRC` environment variable names, else to `~/.netrc` (on Windows `~/_netrc` too),
   like curl and wget read it. It is used only when neither of the above is set.

The credentials are sent right away (so repositories that answer `404` instead of `401`
to anonymous requests work too), and only to the scheme, host and port of the
`distributionUrl` (or to the same host after a redirect from HTTP to HTTPS on the default
ports): never to another host a redirect points to, e.g. a CDN. Redirects from HTTPS to
HTTP are refused.

## Using a Proxy

The Maven distribution is downloaded through a proxy taken from, in this order:

1. Java system properties `https.proxyHost`/`https.proxyPort`, `http.proxyHost`/`http.proxyPort`
   and `http.nonProxyHosts`, given in `JAVA_TOOL_OPTIONS`,
2. the first active `<proxy>` of `~/.m2/settings.xml`, with its `nonProxyHosts`, as
   Maven itself uses it (`${env.NAME}` and `${property}` expressions are resolved),
3. the environment variables `https_proxy` (or `HTTPS_PROXY`), `http_proxy` and
   `no_proxy` (or `NO_PROXY`), as curl reads them, e.g.
   `https_proxy=http://user:password@proxy.example.com:3128`,
4. the proxy settings of the operating system.

The wrapper talks to an HTTP proxy without TLS; the download itself stays encrypted when
the `distributionUrl` is HTTPS. So a proxy URL that starts with `https://` in an
environment variable, which curl would connect to with TLS, is not supported: the wrapper
stops with an error instead of contacting that proxy without encryption, and does not
send the credentials of that URL to a proxy configured elsewhere. Give the `http://` or
`socks5://` URL of the proxy instead. The `<protocol>` of a `settings.xml` proxy does not
select TLS either, as in Maven.

Proxy credentials come from the `username`/`password` of the `settings.xml` proxy, the
proxy URL in the environment variable, or the `https.proxyUser`/`https.proxyPassword`
(or `http.*`) system properties. They are sent once, so a wrong password cannot lock the
account. Encrypted passwords in `settings.xml` are not supported: the wrapper warns and
uses the proxy without credentials, so put them in `${env.NAME}` or one of the other
places instead.

[1]: ./maven-wrapper-plugin

## Trusted Certificates, Timeouts and Retries

Downloads over HTTPS trust the certificates the JDK trusts and, like curl or PowerShell,
those the operating system trusts: the Windows certificate store, the macOS keychain or the
Linux/BSD CA bundle (e.g. `/etc/ssl/certs/ca-certificates.crt`). So a company CA installed
in the operating system, e.g. for a TLS inspecting proxy, works without further setup. If
`javax.net.ssl.trustStore` or `javax.net.ssl.trustStoreType` is set, only that trust store
is used.

A download gives up when connecting takes longer than 30 seconds or no data arrives for
5 minutes. Network errors, timeouts and HTTP `429` or `5xx` responses are retried twice,
other HTTP errors (e.g. `401`, `404`) are not.

## Specifying Maven Distribution Base Path

The environment variable `MAVEN_USER_HOME` can be set to the path which will be used by the wrapper as the base of the Maven distro installation.
By default, the wrapper uses the `$HOME/.m2` as the base directory for installation.

See https://github.com/takari/maven-wrapper/issues/17

## Using a Maven Repository Manager

When using an internal Maven repository manager, you have two options:

1. Set the correct URL to the Maven distro in
  `maven-wrapper.properties` in your project
2. Leave the default URL in the project pointing to Maven Central and set the
  environment variable `MVNW_REPOURL` to your repo manager URL such as
  `https://repo.example.com/central-repo-proxy`. It replaces what comes before
  `/org/apache/maven/` (`/maven/mvnd/` for mvnd) in the `distributionUrl`; other
  URLs and local paths are used as they are.

If `MVNW_REPOURL` is not set, the wrapper uses the environment variable
[`MAVEN_REPO_CENTRAL`](https://maven.apache.org/configure.html)
of Maven 3.10.0 and later, whichever Maven version it installs. It replaces only the URL
of Maven Central, `https://repo.maven.apache.org/maven2`, in the `distributionUrl`. The
`maven.repo.central` user property is not supported.

If `MVNW_REPOURL` is set during the wrapper installation with the
maven-wrapper-plugin, the URL is used in the maven-wrapper.properties file.

If not set, but your mirror URL in your settings.xml is configured, it will be
used.

## Checksum verification of downloaded binaries

To avoid supply-chain-attacks by downloading a corrupted artifact, it
is possible to specify checksums for both the *maven-wrapper.jar* and 
the downloaded distribution. To apply verification, add the expected
file's SHA-256 sum in hex notation, using only small caps, to 
`maven-wrapper.properties`. The property for validating the 
*maven-wrapper.jar* file is named `wrapperSha256Sum` whereas the 
distribution file property is named `distributionSha256Sum`.

Both can also be verified with SHA-512, the checksum Apache publishes for its releases:
`wrapperSha512Sum` and `distributionSha512Sum` (or `-DwrapperSha512Sum=...` and
`-DdistributionSha512Sum=...` of the `wrapper` goal). When both the SHA-256 and the
SHA-512 property are set, both are checked. They are checked before the distribution is
installed. On Unix, checking the *maven-wrapper.jar* needs `sha256sum`/`sha512sum` or
`shasum`.

Instead of looking the checksums up, let the plugin record them right after installing
the wrapper:

```shell
mvn wrapper:wrapper
mvn wrapper:lockdown
```

`wrapper:lockdown` downloads the distribution the way the wrapper does (same
`MVNW_REPOURL` or `MAVEN_REPO_CENTRAL`, proxy and credentials) and, for the `bin` type, takes the committed
*maven-wrapper.jar*. It writes their SHA-256 and SHA-512 checksums to `maven-wrapper.properties`, replacing any
it already holds, and warns when one changes. Run it again after changing the Maven or
wrapper version. The checksums are only as trustworthy as the download made while
locking down, so lock down from a network you trust. For mvnd, the distribution is not
locked down, as its checksums are not supported.

## Internals

Maven Wrapper is composed of 3 pieces:
 
1. [maven-wrapper](./maven-wrapper/), providing the `maven-wrapper.jar` that downloads and installs the target Maven distribution
   (its `DistributionInstaller` source is also embedded in the scripts, for the `only-script` type),

2. [maven-wrapper-distribution](./maven-wrapper-distribution/), that provides `mvnw`/`mvnw.cmd` scripts distributions,

3. [maven-wrapper-plugin](./maven-wrapper-plugin/), the `wrapper` plugin to ease installing Wrapper into a project.
