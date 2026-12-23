"""Lets GitHub's Page workflow deploy dittocode.isy.cat, with no key stored anywhere. Run once, by an owner of the
Google Cloud project, signed in to gcloud; running it again changes nothing.

    python scripts/page-ci-setup.py <Google Cloud project>

GitHub's own token for a run of this repository, on the refs below, is exchanged for a service account's that may deploy
Hosting (every site of the project: Hosting's roles cannot be held to one) and nothing else.
"""
import subprocess
import sys

REPOSITORY = "isycat/dittoCODE"
# The page's branch until its browser target is on dev.
REFS = ["refs/heads/dev", "refs/heads/rbt/project-thread-u9aeq1"]
POOL, PROVIDER, ACCOUNT = "github", "dittocode-page", "dittocode-page"


def gcloud(*arguments, check=True):
    command = subprocess.list2cmdline(["gcloud", *arguments, "--quiet"])
    ran = subprocess.run(command, shell=True, capture_output=True, text=True)
    if check and ran.returncode:
        raise SystemExit(f"{command}\n{ran.stderr}")
    return ran.stdout.strip() if not ran.returncode else None


def main(project):
    member = f"{ACCOUNT}@{project}.iam.gserviceaccount.com"
    pool = [f"--workload-identity-pool={POOL}", "--location=global", f"--project={project}"]
    gcloud("services", "enable", "iam.googleapis.com", "iamcredentials.googleapis.com", "sts.googleapis.com",
           "firebasehosting.googleapis.com", f"--project={project}")
    if gcloud("iam", "service-accounts", "describe", member, f"--project={project}", check=False) is None:
        gcloud("iam", "service-accounts", "create", ACCOUNT, "--display-name=dittoCODE page deploy from GitHub",
               f"--project={project}")
    for role in ["roles/firebasehosting.admin", "roles/serviceusage.serviceUsageConsumer"]:
        gcloud("projects", "add-iam-policy-binding", project, f"--member=serviceAccount:{member}", f"--role={role}",
               "--condition=None")
    if gcloud("iam", "workload-identity-pools", "describe", POOL, "--location=global", f"--project={project}",
              check=False) is None:
        gcloud("iam", "workload-identity-pools", "create", POOL, "--location=global", f"--project={project}")
    condition = f"assertion.repository == '{REPOSITORY}' && assertion.ref in {REFS}"
    exists = gcloud("iam", "workload-identity-pools", "providers", "describe", PROVIDER, *pool, check=False) is not None
    gcloud("iam", "workload-identity-pools", "providers", "update-oidc" if exists else "create-oidc", PROVIDER, *pool,
           "--issuer-uri=https://token.actions.githubusercontent.com",
           "--attribute-mapping=google.subject=assertion.sub,attribute.repository=assertion.repository",
           f"--attribute-condition={condition}")
    number = gcloud("projects", "describe", project, "--format=value(projectNumber)")
    pools = f"projects/{number}/locations/global/workloadIdentityPools/{POOL}"
    gcloud("iam", "service-accounts", "add-iam-policy-binding", member, f"--project={project}",
           "--role=roles/iam.workloadIdentityUser",
           f"--member=principalSet://iam.googleapis.com/{pools}/attribute.repository/{REPOSITORY}")
    print(f"workload_identity_provider: {pools}/providers/{PROVIDER}\nservice_account: {member}")


if len(sys.argv) != 2:
    raise SystemExit(__doc__)
main(sys.argv[1])
