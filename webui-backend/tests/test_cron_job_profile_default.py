"""A cron job an agent creates from a WebUI chat runs under that chat's profile.

The cronjob tool leaves ``profile`` empty unless the model fills it, and the
scheduler runs a profile-less job under its own (root) profile. A phoneagent
reminder then ran without phoneagent's mobile MCP server and skills, so the
WhatsApp message was never sent.
"""
import sys
import types

import api.profiles as profiles
import pytest


@pytest.fixture
def fake_cron(monkeypatch):
    created = []

    def create_job(prompt, schedule, name=None, profile=None, **kwargs):
        created.append(profile)
        return {"id": "job1", "profile": profile}

    cron_pkg = types.ModuleType("cron")
    cron_jobs = types.ModuleType("cron.jobs")
    cron_jobs.create_job = create_job
    cron_pkg.jobs = cron_jobs
    tools_pkg = types.ModuleType("tools")
    cronjob_tools = types.ModuleType("tools.cronjob_tools")
    cronjob_tools.create_job = create_job  # `from cron.jobs import create_job`
    tools_pkg.cronjob_tools = cronjob_tools
    monkeypatch.setitem(sys.modules, "cron", cron_pkg)
    monkeypatch.setitem(sys.modules, "cron.jobs", cron_jobs)
    monkeypatch.setitem(sys.modules, "tools", tools_pkg)
    monkeypatch.setitem(sys.modules, "tools.cronjob_tools", cronjob_tools)
    profiles.install_cron_job_profile_default()
    yield cron_jobs, cronjob_tools, created
    profiles.clear_request_profile()


def test_job_created_in_a_profile_chat_runs_under_that_profile(fake_cron):
    _, tool, created = fake_cron
    profiles.set_request_profile("phoneagent")
    tool.create_job("send the reminder", "once at 09:00")
    assert created == ["phoneagent"]


def test_explicit_profile_is_kept(fake_cron):
    jobs, _, created = fake_cron
    profiles.set_request_profile("phoneagent")
    jobs.create_job("x", "every 1h", profile="john")
    assert created == ["john"]


@pytest.mark.parametrize("request_profile", [None, "default"])
def test_root_or_no_profile_leaves_the_job_unpinned(fake_cron, request_profile):
    jobs, _, created = fake_cron
    if request_profile:
        profiles.set_request_profile(request_profile)
    jobs.create_job("x", "every 1h")
    assert created == [None]


def test_installing_twice_does_not_wrap_twice(fake_cron):
    jobs, tool, _ = fake_cron
    wrapped = jobs.create_job
    profiles.install_cron_job_profile_default()
    assert jobs.create_job is wrapped and tool.create_job is wrapped
