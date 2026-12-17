.DEFAULT_GOAL := help

## Tool Versions
# renovate: datasource=github-releases depName=gi8lino/dev-tools
DEV_TOOLS_VERSION ?= v0.9.0

## Shared development tools

include bin/dev-tools.mk
include $(call dev-tools-module,tag)
include $(call dev-tools-module,help)

##@ Development tools

.PHONY: dev-tools
dev-tools: $(DEV_TAG) $(MAKE_HELP) ## Download the pinned development tools.

##@ Documentation

# renovate: datasource=npm depName=playwright
PLAYWRIGHT_VERSION ?= 1.66.0
PLAYWRIGHT = npx --yes playwright@$(PLAYWRIGHT_VERSION)

.PHONY: screenshots
screenshots: ## Render the dashboard with example data and capture the README screenshot.
	./gradlew renderDashboard
	$(PLAYWRIGHT) install chromium --only-shell
	$(PLAYWRIGHT) screenshot --viewport-size="1440,520" --full-page \
		--wait-for-selector="#certTable tbody tr.status-warn" \
		"file://$(CURDIR)/build/screenshots/dashboard.html" build/screenshots/dashboard.png
	mkdir -p docs
	cp build/screenshots/dashboard.png docs/dashboard.png
