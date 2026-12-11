# Getting Dotshot into F-Droid

`io.github.abijitinu.dotshot.yml` here is the build recipe F-Droid needs. It goes into F-Droid's
own repository, not this one.

## 1. Publish the source

1. Create a public repository at `github.com/abijitinu/dotshot` and push this folder to it.
2. Tag the release and push the tag:

   ```bash
   git tag -a v1.0.0 -m "Dotshot 1.0.0"
   git push origin v1.0.0
   ```

3. Copy the full commit hash, which `git rev-parse v1.0.0^{commit}` prints, into the `commit:`
   line of the recipe.

## 2. Submit the recipe

1. Sign in to GitLab and fork <https://gitlab.com/fdroid/fdroiddata>.
2. In your fork, make a branch named `io.github.abijitinu.dotshot`.
3. Add the recipe as `metadata/io.github.abijitinu.dotshot.yml`.
4. Commit it as `New app: Dotshot` and push. Your fork's CI pipeline builds the app with
   F-Droid's own tools. Fix anything it reports before going on.
5. Open a merge request against `fdroiddata`'s `master` and fill in its checklist.

F-Droid reviewers check the licence, dependencies and build, then merge. The app usually
appears in the client 1 to 2 days after the merge.

## Things reviewers will look at

- **Age of the project.** The inclusion policy asks for apps to have been developed in public
  for about 3 months, unless they already have users or the author maintains other F-Droid apps.
  Submitting early may get a "come back later" answer. Opening a Request For Packaging issue at
  <https://gitlab.com/fdroid/rfp/-/issues> first is a good way to ask.
- **Application ID.** F-Droid advises an ID based on a domain you control. `io.github.abijitinu`
  matches the GitHub Pages address of the repository owner, which is commonly accepted. The ID
  can never change after release, so decide before submitting.
- **Dependencies.** All come from Google Maven and Maven Central under the Apache 2.0 licence.
  There are no Google Play Services, Firebase, analytics or ads.
- **AI involvement.** This app was written with an AI assistant (Claude). F-Droid's published
  policy says nothing about that, but disclose it in the merge request if asked.

## Later releases

Raise `versionCode` and `versionName` in `app/build.gradle.kts`, add
`fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`, commit, and push a tag such as
`v1.1.0`. With `UpdateCheckMode: Tags`, F-Droid finds and builds new tags on its own.
