FROM ghcr.io/graalvm/native-image-community:25i6-25.0.5.1-ol10@sha256:821333cda14e1f820a6905960f2ff415c6c8ef9fa4ee0978e5b04083bbea0feb

# Native Image bases default to the native-image launcher. This shared dev/CI
# image must accept arbitrary commands supplied by Docker and GitHub Actions.
ENTRYPOINT []

# Oracle Linux minimal glibc includes C.UTF-8, not necessarily en_US.UTF-8.
# The JVM uses the process locale when encoding Unicode filesystem paths.
ENV LANG=C.UTF-8

USER root

RUN microdnf install -y \
        bash-completion \
        file \
        binutils \
        findutils \
        diffutils \
        git \
        gzip \
        shadow-utils \
        tar \
        unzip \
        xz \
        procps \
        time \
        sudo \
        python3 \
    && microdnf clean all

RUN microdnf install -y \
        --enablerepo=ol10_codeready_builder \
        maven \
        maven-unbound \
    && microdnf clean all

ENV PATH="${JAVA_HOME}/bin:${PATH}"

ARG GH_VERSION=2.100.0
ARG GH_LINUX_AMD64_SHA256=e4d4bb4498e8d007abe545b6568926793ace1b6447da598294a610018cb164be

RUN curl --fail --location --silent --show-error \
        "https://github.com/cli/cli/releases/download/v${GH_VERSION}/gh_${GH_VERSION}_linux_amd64.tar.gz" \
        --output /tmp/gh.tar.gz \
    && echo "${GH_LINUX_AMD64_SHA256}  /tmp/gh.tar.gz" | sha256sum --check --strict - \
    && tar --extract --gzip \
        --file /tmp/gh.tar.gz \
        --directory /opt \
    && ln --symbolic "/opt/gh_${GH_VERSION}_linux_amd64/bin/gh" /usr/local/bin/gh \
    && gh --version \
    && rm /tmp/gh.tar.gz

# Released Protos for repository automation, separate from the checkout's
# bin/protos. Run as root, the official installer uses /usr/local. Its script is
# pinned to the release commit, and it verifies the published archive checksum.
ARG PROTOS_VERSION=0.4.387
ARG PROTOS_INSTALLER_COMMIT=06e9eab7b6d6c502698003b9532ece6e320e0264
ARG PROTOS_INSTALLER_SHA256=4e025df0531fc21f7c307261e88b09f54872a3bd0981ab70f9ec571a29a7c172

RUN curl --fail --location --silent --show-error \
        "https://raw.githubusercontent.com/protoslang/protos/${PROTOS_INSTALLER_COMMIT}/dist/install.sh" \
        --output /tmp/protos-install.sh \
    && echo "${PROTOS_INSTALLER_SHA256}  /tmp/protos-install.sh" | sha256sum --check --strict - \
    && sh /tmp/protos-install.sh --native --tag "v${PROTOS_VERSION}" \
    && test "$(/usr/local/bin/protos --version)" = "Protos ${PROTOS_VERSION}" \
    && rm /tmp/protos-install.sh

RUN useradd --create-home --shell /bin/bash vscode \
    && echo "vscode ALL=(root) NOPASSWD:ALL" > /etc/sudoers.d/vscode \
    && chmod 0440 /etc/sudoers.d/vscode

USER vscode

RUN curl -fsSL https://claude.ai/install.sh | bash

WORKDIR /workspaces/protos

ENV MAVEN_OPTS="--enable-native-access=ALL-UNNAMED --sun-misc-unsafe-memory-access=allow"
