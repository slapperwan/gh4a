/*
 * Copyright 2011 Azwan Adli Abdullah
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.gh4a.fragment;

import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import androidx.annotation.NonNull;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import com.gh4a.ApiRequestException;
import com.gh4a.Gh4Application;
import com.gh4a.R;
import com.gh4a.ServiceFactory;
import com.gh4a.activities.CollaboratorListActivity;
import com.gh4a.activities.ContributorListActivity;
import com.gh4a.activities.ForkListActivity;
import com.gh4a.activities.IssueListActivity;
import com.gh4a.activities.ReleaseListActivity;
import com.gh4a.activities.RepositoryActivity;
import com.gh4a.activities.StargazerListActivity;
import com.gh4a.activities.UserActivity;
import com.gh4a.activities.WatcherListActivity;
import com.gh4a.activities.WikiListActivity;
import com.gh4a.utils.ApiHelpers;
import com.gh4a.utils.HtmlUtils;
import com.gh4a.utils.HttpImageGetter;
import com.gh4a.utils.IntentUtils;
import com.gh4a.utils.RxUtils;
import com.gh4a.utils.StarListHelper;
import com.gh4a.utils.StringUtils;
import com.gh4a.utils.UiUtils;
import com.gh4a.widget.IntentSpan;
import com.meisolsson.githubsdk.model.Permissions;
import com.meisolsson.githubsdk.model.Repository;
import com.meisolsson.githubsdk.model.SearchPage;
import com.meisolsson.githubsdk.model.Subscription;
import com.meisolsson.githubsdk.model.request.activity.SubscriptionRequest;
import com.meisolsson.githubsdk.service.activity.StarringService;
import com.meisolsson.githubsdk.service.activity.WatchingService;
import com.meisolsson.githubsdk.service.repositories.RepositoryContentService;
import com.meisolsson.githubsdk.service.search.SearchService;
import com.gh4a.widget.OverviewRow;
import com.vdurmont.emoji.EmojiParser;

import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import androidx.appcompat.app.AlertDialog;
import io.reactivex.Single;
import retrofit2.Response;

public class RepositoryFragment extends LoadingFragmentBase implements
        OverviewRow.OnIconClickListener {
    public static RepositoryFragment newInstance(Repository repository, String ref) {
        RepositoryFragment f = new RepositoryFragment();

        Bundle args = new Bundle();
        args.putParcelable("repo", repository);
        args.putString("ref", ref);
        f.setArguments(args);

        return f;
    }

    private static final int ID_LOADER_README = 0;
    private static final int ID_LOADER_PULL_REQUEST_COUNT = 1;
    private static final int ID_LOADER_WATCHING = 2;
    private static final int ID_LOADER_STARRING = 3;

    private static final String STATE_KEY_IS_README_EXPANDED = "is_readme_expanded";
    private static final String STATE_KEY_IS_README_LOADED = "is_readme_loaded";

    private Repository mRepository;
    private View mContentView;
    private OverviewRow mWatcherRow;
    private OverviewRow mStarsRow;
    private String mRef;
    private HttpImageGetter mImageGetter;
    private TextView mReadmeView;
    private View mLoadingView;
    private TextView mReadmeTitleView;
    private Boolean mIsWatching = null;
    private Boolean mIsStarring = null;
    private boolean mIsReadmeLoaded = false;
    private boolean mIsReadmeExpanded = false;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mRepository = getArguments().getParcelable("repo");
        mRef = getArguments().getString("ref");
    }

    @Override
    protected View onCreateContentView(LayoutInflater inflater, ViewGroup parent) {
        mContentView = inflater.inflate(R.layout.repository, parent, false);
        mReadmeView = mContentView.findViewById(R.id.readme);
        mLoadingView = mContentView.findViewById(R.id.pb_readme);
        mReadmeTitleView = mContentView.findViewById(R.id.readme_title);
        return mContentView;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        mImageGetter.destroy();
        mImageGetter = null;
    }

    @Override
    public void onRefresh() {
        if (mReadmeView != null) {
            mReadmeView.setVisibility(View.GONE);
        }
        if (mLoadingView != null && mIsReadmeExpanded) {
            mLoadingView.setVisibility(View.VISIBLE);
        }
        if (mContentView != null) {
            OverviewRow issuesRow = mContentView.findViewById(R.id.issues_row);
            issuesRow.setText(null);
            OverviewRow pullsRow = mContentView.findViewById(R.id.pulls_row);
            pullsRow.setText(null);
        }
        if (mIsWatching != null && mWatcherRow != null) {
            mWatcherRow.setText(null);
        }
        mIsWatching = null;
        if (mIsStarring != null && mStarsRow != null) {
            mStarsRow.setText(null);
        }
        mIsStarring = null;
        if (mImageGetter != null) {
            mImageGetter.clearHtmlCache();
        }
        if (mIsReadmeLoaded) {
            loadReadme(true);
        }
        loadPullRequestCount(true);
        loadStarringState(true);
        loadWatchingState(true);
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        mImageGetter = new HttpImageGetter(getActivity());
        fillData();
        setContentShown(true);

        if (savedInstanceState != null) {
            mIsReadmeExpanded = savedInstanceState.getBoolean(STATE_KEY_IS_README_EXPANDED, false);
            mIsReadmeLoaded = savedInstanceState.getBoolean(STATE_KEY_IS_README_LOADED, false);
        }

        if (mIsReadmeExpanded || mIsReadmeLoaded) {
            loadReadme(false);
        }
        loadPullRequestCount(false);
        loadWatchingState(false);
        loadStarringState(false);

        updateReadmeVisibility();
    }

    @Override
    public void onResume() {
        super.onResume();
        mImageGetter.resume();
    }

    @Override
    public void onPause() {
        super.onPause();
        mImageGetter.pause();
    }

    @Override
    public void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_KEY_IS_README_EXPANDED, mIsReadmeExpanded);
        outState.putBoolean(STATE_KEY_IS_README_LOADED, mIsReadmeLoaded);
    }

    public void setRef(String ref) {
        mRef = ref;
        getArguments().putString("ref", ref);

        // Reload readme
        if (mIsReadmeLoaded) {
            loadReadme(true);
        }
        if (mReadmeView != null) {
            mReadmeView.setVisibility(View.GONE);
        }
        if (mLoadingView != null && mIsReadmeExpanded) {
            mLoadingView.setVisibility(View.VISIBLE);
        }
    }

    private void fillData() {
        TextView tvRepoName = mContentView.findViewById(R.id.tv_repo_name);
        IntentSpan repoSpan = new IntentSpan(tvRepoName.getContext(),
                context -> UserActivity.makeIntent(context, mRepository.owner()));
        SpannableStringBuilder repoName = new SpannableStringBuilder();
        repoName.append(mRepository.owner().login());
        repoName.append("/");
        repoName.append(mRepository.name());
        repoName.setSpan(repoSpan, 0, mRepository.owner().login().length(), 0);
        tvRepoName.setText(repoName);

        fillTextView(R.id.tv_desc, 0, mRepository.description());
        fillTextView(R.id.tv_url, 0, mRepository.homepage());

        final String owner = mRepository.owner().login();
        final String name = mRepository.name();

        OverviewRow forkParentRow = mContentView.findViewById(R.id.fork_parent_row);
        if (mRepository.isFork() && mRepository.parent() != null) {
            Repository parent = mRepository.parent();
            forkParentRow.setVisibility(View.VISIBLE);
            forkParentRow.setText(getForkedFromTextWithHighlight(parent));
            forkParentRow.setClickIntent(RepositoryActivity.makeIntent(getActivity(), parent));
        } else {
            forkParentRow.setVisibility(View.GONE);
        }

        OverviewRow privateRow = mContentView.findViewById(R.id.private_row);
        privateRow.setVisibility(mRepository.isPrivate() ? View.VISIBLE : View.GONE);

        OverviewRow languageRow = mContentView.findViewById(R.id.language_row);
        languageRow.setVisibility(StringUtils.isBlank(mRepository.language())
                ? View.GONE : View.VISIBLE);
        languageRow.setText(getString(R.string.repo_language, mRepository.language()));

        boolean showOverviewRowDivider = forkParentRow.getVisibility() == View.VISIBLE
                || privateRow.getVisibility() == View.VISIBLE
                || languageRow.getVisibility() == View.VISIBLE;
        mContentView.findViewById(R.id.repository_overview_row_divider)
                .setVisibility(showOverviewRowDivider ? View.VISIBLE : View.GONE);

        OverviewRow issuesRow = mContentView.findViewById(R.id.issues_row);
        issuesRow.setVisibility(mRepository.hasIssues() ? View.VISIBLE : View.GONE);
        issuesRow.setClickIntent(IssueListActivity.makeIntent(getActivity(), owner, name));

        OverviewRow pullsRow = mContentView.findViewById(R.id.pulls_row);
        pullsRow.setClickIntent(IssueListActivity.makeIntent(getActivity(), owner, name, true));

        OverviewRow forksRow = mContentView.findViewById(R.id.forks_row);
        forksRow.setText(getResources().getQuantityString(R.plurals.fork,
                mRepository.forksCount(), mRepository.forksCount()));
        forksRow.setClickIntent(ForkListActivity.makeIntent(getActivity(), owner, name));

        mStarsRow = mContentView.findViewById(R.id.stars_row);
        mStarsRow.setIconClickListener(this);
        mStarsRow.setClickIntent(StargazerListActivity.makeIntent(getActivity(), owner, name));

        mWatcherRow = mContentView.findViewById(R.id.watchers_row);
        mWatcherRow.setIconClickListener(this);
        mWatcherRow.setClickIntent(WatcherListActivity.makeIntent(getActivity(), owner, name));

        if (!Gh4Application.get().isAuthorized()) {
            updateWatcherUi();
            updateStargazerUi();
        }

        mReadmeTitleView.setOnClickListener(view -> toggleReadmeExpanded());
        mContentView.findViewById(R.id.tv_contributors_label).setOnClickListener(this::onOtherInfoLabelClick);
        mContentView.findViewById(R.id.tv_releases_label).setOnClickListener(this::onOtherInfoLabelClick);

        Permissions permissions = mRepository.permissions();
        updateClickableLabel(R.id.tv_collaborators_label, permissions != null && permissions.push());
        updateClickableLabel(R.id.tv_wiki_label, mRepository.hasWiki());
        updateClickableLabel(R.id.tv_discussions_label, mRepository.hasDiscussions());
    }

    @NonNull
    private SpannableString getForkedFromTextWithHighlight(Repository parent) {
        String forkedFromText = getString(R.string.forked_from, parent.fullName());
        SpannableString spannableString = new SpannableString(forkedFromText);
        ForegroundColorSpan colorSpan = new ForegroundColorSpan(UiUtils.resolveColor(getContext(), android.R.attr.textColorLink));
        spannableString.setSpan(colorSpan, forkedFromText.indexOf(parent.fullName()), forkedFromText.length(), Spanned.SPAN_INCLUSIVE_INCLUSIVE);
        return spannableString;
    }

    private void updateClickableLabel(int id, boolean enable) {
        View view = mContentView.findViewById(id);
        if (enable) {
            view.setOnClickListener(this::onOtherInfoLabelClick);
            view.setVisibility(View.VISIBLE);
        } else {
            view.setVisibility(View.GONE);
        }
    }

    private void fillTextView(int id, int stringId, String text) {
        TextView view = mContentView.findViewById(id);

        if (!StringUtils.isBlank(text)) {
            if (stringId != 0) {
                view.setText(getString(stringId, text));
            } else {
                view.setText(EmojiParser.parseToUnicode(text));
            }
            view.setVisibility(View.VISIBLE);
        } else {
            view.setVisibility(View.GONE);
        }
    }

    private void updateStargazerUi() {
        mStarsRow.setText(getResources().getQuantityString(R.plurals.star,
                mRepository.stargazersCount(), mRepository.stargazersCount()));
        mStarsRow.setToggleState(mIsStarring != null && mIsStarring);
    }

    private void updateWatcherUi() {
        mWatcherRow.setText(getResources().getQuantityString(R.plurals.watcher,
                mRepository.subscribersCount(), mRepository.subscribersCount()));
        mWatcherRow.setToggleState(mIsWatching != null && mIsWatching);
    }

    private void onOtherInfoLabelClick(View view) {
        int id = view.getId();

        if (id == R.id.tv_discussions_label) {
            IntentUtils.openInCustomTabOrBrowser(getActivity(), Uri.parse(mRepository.htmlUrl() + "/discussions"));
            return;
        }

        String owner = mRepository.owner().login();
        String name = mRepository.name();
        Intent intent = null;

        if (id == R.id.tv_contributors_label) {
            intent = ContributorListActivity.makeIntent(getActivity(), owner, name);
        } else if (id == R.id.tv_collaborators_label) {
            intent = CollaboratorListActivity.makeIntent(getActivity(), owner, name);
        } else if (id == R.id.tv_wiki_label) {
            intent = WikiListActivity.makeIntent(getActivity(), owner, name, null);
        } else if (id == R.id.tv_releases_label) {
            intent = ReleaseListActivity.makeIntent(getActivity(), owner, name);
        }

        if (intent != null) {
            startActivity(intent);
        }
    }

    @Override
    public void onIconClick(OverviewRow row) {
        if (row == mWatcherRow && mIsWatching != null) {
            mWatcherRow.setText(null);
            toggleWatchingState();
        } else if (row == mStarsRow && mIsStarring != null) {
            mStarsRow.setText(null);
            if (mIsStarring) {
                // Like the star menu on github.com: edit the star lists or unstar
                loadStarListsAndShowDialog(true);
            } else {
                toggleStarringState();
            }
        }
    }

    private void toggleReadmeExpanded() {
        mIsReadmeExpanded = !mIsReadmeExpanded;

        if (mIsReadmeExpanded && !mIsReadmeLoaded) {
            loadReadme(false);
        }

        updateReadmeVisibility();
    }

    private void updateReadmeVisibility() {
        mReadmeView.setVisibility(mIsReadmeExpanded && mIsReadmeLoaded ? View.VISIBLE : View.GONE);
        mLoadingView.setVisibility(
                mIsReadmeExpanded && !mIsReadmeLoaded ? View.VISIBLE : View.GONE);

        int drawableRes = mIsReadmeExpanded ? R.drawable.drop_up_arrow : R.drawable.drop_down_arrow;
        mReadmeTitleView.setCompoundDrawablesWithIntrinsicBounds(0, 0, drawableRes, 0);
    }


    private void loadReadme(boolean force) {
        Context context = getActivity();
        Long id = mRepository.id();
        String repoOwner = mRepository.owner().login();
        String repoName = mRepository.name();
        RepositoryContentService service = ServiceFactory.get(RepositoryContentService.class, force);

        service.getReadmeHtml(repoOwner, repoName, mRef)
                .map(ApiHelpers::throwOnFailure)
                .map(Optional::of)
                .compose(RxUtils.mapFailureToValue(HttpURLConnection.HTTP_NOT_FOUND, Optional.<String>empty()))
                .map(htmlOpt -> {
                    if (htmlOpt.isPresent()) {
                        String html = HtmlUtils.rewriteRelativeUrls(htmlOpt.get(),
                                repoOwner, repoName, mRef != null ? mRef : mRepository.defaultBranch(), "");
                        mImageGetter.encode(context, id, html);
                        return Optional.of(html);
                    }
                    return Optional.<String>empty();
                })
                .compose(makeLoaderSingle(ID_LOADER_README, force))
                .doOnSubscribe(disposable -> {
                    mIsReadmeLoaded = false;
                    updateReadmeVisibility();
                })
                .subscribe(readmeOpt -> {
                    if (readmeOpt.isPresent()) {
                        mImageGetter.bind(mReadmeView, readmeOpt.get(), id);
                    } else {
                        mReadmeView.setText(R.string.repo_no_readme);
                        mReadmeView.setTypeface(Typeface.DEFAULT, Typeface.ITALIC);
                    }
                    mIsReadmeLoaded = true;
                    updateReadmeVisibility();
                }, this::handleLoadFailure);
    }

    private void loadPullRequestCount(boolean force) {
        SearchService service = ServiceFactory.get(SearchService.class, force, 1);
        String query = String.format(Locale.US, "type:pr repo:%s/%s state:open",
                mRepository.owner().login(), mRepository.name());

        service.searchIssues(query, null, null, 0)
                .map(ApiHelpers::throwOnFailure)
                .map(SearchPage::totalCount)
                .compose(makeLoaderSingle(ID_LOADER_PULL_REQUEST_COUNT, force))
                .subscribe(count -> {
                    int totalCount = count.intValue();
                    int issueCount = mRepository.openIssuesCount() - totalCount;

                    OverviewRow issuesRow = mContentView.findViewById(R.id.issues_row);
                    issuesRow.setText(getResources().getQuantityString(R.plurals.issue, issueCount, issueCount));

                    OverviewRow pullsRow = mContentView.findViewById(R.id.pulls_row);
                    pullsRow.setText(getResources().getQuantityString(R.plurals.pull_request, totalCount, totalCount));
                }, this::handleLoadFailure);
    }

    private void toggleStarringState() {
        StarringService service = ServiceFactory.get(StarringService.class, false);
        Single<Response<Void>> responseSingle = mIsStarring
                ? service.unstarRepository(mRepository.owner().login(), mRepository.name())
                : service.starRepository(mRepository.owner().login(), mRepository.name());
        responseSingle.map(ApiHelpers::mapToBooleanOrThrowOnFailure)
                .compose(RxUtils::doInBackground)
                .subscribe(result -> {
                    if (mIsStarring != null) {
                        mIsStarring = !mIsStarring;
                        mRepository = mRepository.toBuilder()
                                .stargazersCount(mRepository.stargazersCount() + (mIsStarring ? 1 : -1))
                                .build();
                        updateStargazerUi();
                        if (mIsStarring) {
                            mStarsRow.setText(null);
                            loadStarListsAndShowDialog(false);
                        }
                    }
                }, error -> {
                    handleActionFailure("Updating repo starring state failed", error);
                    updateStargazerUi();
                });

    }

    private void loadStarListsAndShowDialog(boolean offerUnstar) {
        StarListHelper.loadLists(mRepository.owner().login(), mRepository.name())
                .compose(RxUtils::doInBackground)
                .subscribe(state -> {
                    updateStargazerUi();
                    if (!isAdded()) {
                        return;
                    }
                    if (!state.lists.isEmpty()) {
                        showStarListsDialog(state, offerUnstar);
                    } else if (offerUnstar) {
                        // Without any lists, the star icon simply toggles as before
                        mStarsRow.setText(null);
                        toggleStarringState();
                    }
                }, error -> {
                    updateStargazerUi();
                    Log.w(Gh4Application.LOG_TAG, "Loading star lists failed", error);
                    if (!isAdded()) {
                        return;
                    }
                    AlertDialog.Builder builder = new AlertDialog.Builder(requireContext())
                            .setTitle(R.string.repo_lists_load_failed)
                            .setMessage(describeStarListsError(error));
                    if (offerUnstar) {
                        builder.setPositiveButton(R.string.repo_unstar_action,
                                        (dialog, which) -> unstarFromDialog())
                                .setNegativeButton(R.string.cancel, null);
                    } else {
                        builder.setPositiveButton(R.string.ok, null);
                    }
                    builder.show();
                });
    }

    private static String describeStarListsError(Throwable error) {
        String message = error.getMessage();
        if (error instanceof ApiRequestException) {
            message = "HTTP " + ((ApiRequestException) error).getStatus()
                    + (message != null ? ": " + message : "");
        }
        return message != null ? message : error.getClass().getSimpleName();
    }

    private void showStarListsDialog(StarListHelper.StarListState state, boolean offerUnstar) {
        final int count = state.lists.size();
        final String[] names = new String[count];
        final boolean[] initial = new boolean[count];
        final boolean[] checked = new boolean[count];
        for (int i = 0; i < count; i++) {
            names[i] = state.lists.get(i).name;
            initial[i] = state.lists.get(i).containsRepository;
            checked[i] = initial[i];
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(requireContext())
                .setTitle(R.string.repo_lists_title)
                .setMultiChoiceItems(names, checked,
                        (dialog, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton(R.string.save, (dialog, which) -> {
                    List<String> listIds = new ArrayList<>();
                    boolean changed = false;
                    for (int i = 0; i < count; i++) {
                        if (checked[i]) {
                            listIds.add(state.lists.get(i).id);
                        }
                        changed |= checked[i] != initial[i];
                    }
                    if (changed) {
                        updateStarLists(state.repositoryId, listIds);
                    }
                })
                .setNegativeButton(R.string.cancel, null);
        if (offerUnstar) {
            builder.setNeutralButton(R.string.repo_unstar_action,
                    (dialog, which) -> unstarFromDialog());
        }
        builder.show();
    }

    private void unstarFromDialog() {
        if (mIsStarring != null && mIsStarring) {
            mStarsRow.setText(null);
            toggleStarringState();
        }
    }

    private void updateStarLists(String repositoryId, List<String> listIds) {
        StarListHelper.updateLists(repositoryId, listIds)
                .compose(RxUtils::doInBackground)
                .subscribe(result -> Toast.makeText(Gh4Application.get(),
                                R.string.repo_lists_updated, Toast.LENGTH_SHORT).show(),
                        error -> {
                            Log.w(Gh4Application.LOG_TAG, "Updating star lists failed", error);
                            if (isAdded()) {
                                new AlertDialog.Builder(requireContext())
                                        .setTitle(R.string.repo_lists_update_failed)
                                        .setMessage(describeStarListsError(error))
                                        .setPositiveButton(R.string.ok, null)
                                        .show();
                            }
                        });
    }

    private void toggleWatchingState() {
        WatchingService service = ServiceFactory.get(WatchingService.class, false);
        final String repoOwner = mRepository.owner().login(), repoName = mRepository.name();
        final Single<Boolean> responseSingle;

        if (mIsWatching) {
            responseSingle = service.deleteRepositorySubscription(repoOwner, repoName)
                    .map(ApiHelpers::mapToBooleanOrThrowOnFailure)
                    .map(result -> false);
        } else {
            SubscriptionRequest request = SubscriptionRequest.builder()
                    .subscribed(true)
                    .build();
            responseSingle = service.setRepositorySubscription(repoOwner, repoName, request)
                    .map(ApiHelpers::throwOnFailure)
                    .map(sub -> sub.subscribed());
        }

        responseSingle.compose(RxUtils::doInBackground)
                .subscribe(result -> {
                    if (mIsWatching != null) {
                        mIsWatching = result;
                        mRepository = mRepository.toBuilder()
                                .subscribersCount(mRepository.subscribersCount() + (mIsWatching ? 1 : -1))
                                .build();
                        updateWatcherUi();
                    }
                }, error -> {
                    handleActionFailure("Updating repo watching state failed", error);
                    updateWatcherUi();
                });
    }


    private void loadStarringState(boolean force) {
        if (!Gh4Application.get().isAuthorized()) {
            return;
        }
        StarringService service = ServiceFactory.get(StarringService.class, force);
        service.checkIfRepositoryIsStarred(mRepository.owner().login(), mRepository.name())
                .map(ApiHelpers::mapToBooleanOrThrowOnFailure)
                .compose(makeLoaderSingle(ID_LOADER_STARRING, force))
                .subscribe(result -> {
                    mIsStarring = result;
                    updateStargazerUi();
                }, this::handleLoadFailure);
    }

    private void loadWatchingState(boolean force) {
        if (!Gh4Application.get().isAuthorized()) {
            return;
        }
        WatchingService service = ServiceFactory.get(WatchingService.class, force);
        service.getRepositorySubscription(mRepository.owner().login(), mRepository.name())
                .map(ApiHelpers::throwOnFailure)
                .map(Subscription::subscribed)
                // 404 means 'not subscribed'
                .compose(RxUtils.mapFailureToValue(HttpURLConnection.HTTP_NOT_FOUND, false))
                .compose(makeLoaderSingle(ID_LOADER_WATCHING, force))
                .subscribe(result -> {
                    mIsWatching = result;
                    updateWatcherUi();
                }, this::handleLoadFailure);
    }


}
