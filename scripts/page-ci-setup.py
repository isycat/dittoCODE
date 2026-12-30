"""Makes dittocode.isy.cat's own Google Cloud project: a Firebase Hosting site, and a sign-in that lets this
repository's releases deploy to it with no key stored. Nothing else is made. Run once by the account that will own
the project, signed in to gcloud; running it again changes nothing.

    python scripts/page-ci-setup.py <new project> <a project whose organisation or folder it goes under>

GitHub's own token for a run is exchanged for a service account's that holds Firebase Hosting Admin and no other role.
"""
import json
import subprocess
import sys
import time
import urllib.error
import urllib.request

# The repository by its number, which no other can take over.
REPOSITORY_ID = "1487116543"
POOL, PROVIDER, ACCOUNT = "github", "dittocode", "page-deploy"


def gcloud(*arguments, check=True):
    command = subprocess.list2cmdline(["gcloud", *arguments, "--quiet"])
    ran = subprocess.run(command, shell=True, capture_output=True, text=True)
    if check and ran.returncode:
        raise SystemExit(f"{command}\n{ran.stderr}")
    return ran.stdout.strip() if not ran.returncode else None


def google(project, method, url, body=None):
    request = urllib.request.Request(url, method=method, data=None if body is None else json.dumps(body).encode(), headers={
        "Authorization": "Bearer " + gcloud("auth", "print-access-token"), "x-goog-user-project": project,
        "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(request, timeout=120) as response:
            return json.loads(response.read() or b"{}")
    except urllib.error.HTTPError as error:
        if error.code == 404:
            return None
        raise SystemExit(f"{method} {url}: {error.code} {error.read().decode()}")


def main(project, beside):
    if gcloud("projects", "describe", project, check=False) is None:
        kind, parent = (gcloud("projects", "describe", beside, "--format=value(parent.type,parent.id)").split() + ["", ""])[:2]
        where = [f"--{kind}={parent}"] if kind in ("organization", "folder") else []
        gcloud("projects", "create", project, "--name=dittoCODE", *where)
    gcloud("services", "enable", "firebase.googleapis.com", "firebasehosting.googleapis.com", "iam.googleapis.com",
           "iamcredentials.googleapis.com", "sts.googleapis.com", f"--project={project}")

    firebase = "https://firebase.googleapis.com/v1beta1"
    if google(project, "GET", f"{firebase}/projects/{project}") is None:
        operation = google(project, "POST", f"{firebase}/projects/{project}:addFirebase", {})
        while not operation.get("done"):
            time.sleep(5)
            operation = google(project, "GET", f"{firebase}/{operation['name']}")
        if "error" in operation:
            raise SystemExit(f"Adding Firebase: {operation['error']}")

    hosting = f"https://firebasehosting.googleapis.com/v1beta1/projects/{project}/sites"
    sites = (google(project, "GET", hosting) or {}).get("sites") or [google(project, "POST", f"{hosting}?siteId={project}-app", {})]
    site = sites[0]["name"].rsplit("/", 1)[-1]

    member = f"{ACCOUNT}@{project}.iam.gserviceaccount.com"
    if gcloud("iam", "service-accounts", "describe", member, f"--project={project}", check=False) is None:
        gcloud("iam", "service-accounts", "create", ACCOUNT, "--display-name=Page deploy from GitHub", f"--project={project}")
        time.sleep(10)
    gcloud("projects", "add-iam-policy-binding", project, f"--member=serviceAccount:{member}",
           "--role=roles/firebasehosting.admin", "--condition=None")
    pool = [f"--workload-identity-pool={POOL}", "--location=global", f"--project={project}"]
    if gcloud("iam", "workload-identity-pools", "describe", POOL, "--location=global", f"--project={project}",
              check=False) is None:
        gcloud("iam", "workload-identity-pools", "create", POOL, "--location=global", f"--project={project}")
    # A release tag's run of the release workflow, and nothing else.
    condition = (f"assertion.repository_id == '{REPOSITORY_ID}' && assertion.ref_type == 'tag' && "
                 "assertion.ref.startsWith('refs/tags/release-') && assertion.workflow_ref.contains('/.github/workflows/release.yml@')")
    if gcloud("iam", "workload-identity-pools", "providers", "describe", PROVIDER, *pool, check=False) is None:
        gcloud("iam", "workload-identity-pools", "providers", "create-oidc", PROVIDER, *pool,
               "--issuer-uri=https://token.actions.githubusercontent.com",
               "--attribute-mapping=google.subject=assertion.sub,attribute.repository_id=assertion.repository_id",
               f"--attribute-condition={condition}")
    number = gcloud("projects", "describe", project, "--format=value(projectNumber)")
    pools = f"projects/{number}/locations/global/workloadIdentityPools/{POOL}"
    gcloud("iam", "service-accounts", "add-iam-policy-binding", member, f"--project={project}",
           "--role=roles/iam.workloadIdentityUser",
           f"--member=principalSet://iam.googleapis.com/{pools}/attribute.repository_id/{REPOSITORY_ID}")
    print(f"site: {site}\nworkload_identity_provider: {pools}/providers/{PROVIDER}\nservice_account: {member}")


if len(sys.argv) != 3:
    raise SystemExit(__doc__)
main(*sys.argv[1:])
