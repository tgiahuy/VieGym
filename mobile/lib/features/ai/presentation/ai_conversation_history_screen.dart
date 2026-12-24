import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../core/theme/app_theme.dart';
import '../../auth/application/auth_controller.dart';
import '../data/ai_repository.dart';
import '../domain/ai_models.dart';

class AiConversationHistoryScreen extends ConsumerStatefulWidget {
  const AiConversationHistoryScreen({super.key});

  @override
  ConsumerState<AiConversationHistoryScreen> createState() =>
      _AiConversationHistoryScreenState();
}

class _AiConversationHistoryScreenState
    extends ConsumerState<AiConversationHistoryScreen> {
  late Future<List<AiConversationSummary>> _future;
  String? _accountId;

  @override
  void initState() {
    super.initState();
    final auth = ref.read(authProvider);
    _accountId = auth.isAuthenticated ? auth.user?.id : null;
    _future = _loadConversations();
  }

  Future<List<AiConversationSummary>> _loadConversations() => _accountId == null
      ? Future.value(const [])
      : ref.read(aiRepositoryProvider).getConversations();

  void _reload() {
    setState(() {
      _future = _loadConversations();
    });
  }

  @override
  Widget build(BuildContext context) {
    final accountId = ref.watch(
      authProvider.select(
        (auth) => auth.isAuthenticated ? auth.user?.id : null,
      ),
    );
    if (_accountId != accountId) {
      _accountId = accountId;
      _future = _loadConversations();
    }
    return Scaffold(
      appBar: AppBar(title: const Text('Lịch sử AI Coach')),
      body: FutureBuilder<List<AiConversationSummary>>(
        future: _future,
        builder: (context, snapshot) {
          if (snapshot.connectionState == ConnectionState.waiting) {
            return const Center(child: CircularProgressIndicator());
          }
          if (snapshot.hasError) {
            return Center(
              child: Padding(
                padding: const EdgeInsets.all(24),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    const Icon(Icons.cloud_off_rounded, size: 36),
                    const SizedBox(height: 12),
                    const Text('Không thể tải lịch sử trò chuyện.'),
                    const SizedBox(height: 12),
                    OutlinedButton(
                      onPressed: _reload,
                      child: const Text('Thử lại'),
                    ),
                  ],
                ),
              ),
            );
          }
          final conversations = snapshot.data ?? const [];
          if (conversations.isEmpty) {
            return const Center(
              child: Text(
                'Chưa có cuộc trò chuyện nào.',
                style: TextStyle(color: AppColors.textSecondary),
              ),
            );
          }
          return RefreshIndicator(
            onRefresh: () async => _reload(),
            child: ListView.separated(
              padding: const EdgeInsets.all(16),
              itemCount: conversations.length,
              separatorBuilder: (_, _) => const SizedBox(height: 8),
              itemBuilder: (context, index) {
                final item = conversations[index];
                final personalized = item.requestedMode == 'PERSONALIZED';
                return Card(
                  child: ListTile(
                    onTap: () => context.push('/ai/history/${item.id}'),
                    leading: Icon(
                      personalized
                          ? Icons.auto_awesome_rounded
                          : Icons.public_rounded,
                      color: personalized ? AppColors.aiViolet : AppColors.info,
                    ),
                    title: Text(
                      item.title,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: const TextStyle(fontWeight: FontWeight.w800),
                    ),
                    subtitle: Text(
                      item.preview?.isNotEmpty == true
                          ? item.preview!
                          : personalized
                          ? 'Cá nhân hóa'
                          : 'Kiến thức chung',
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                    ),
                  ),
                );
              },
            ),
          );
        },
      ),
    );
  }
}

class AiConversationDetailScreen extends ConsumerWidget {
  const AiConversationDetailScreen({required this.conversationId, super.key});

  final int conversationId;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final accountId = ref.watch(
      authProvider.select(
        (auth) => auth.isAuthenticated ? auth.user?.id : null,
      ),
    );
    if (accountId == null) {
      return const Scaffold(
        body: Center(child: Text('Hãy đăng nhập để xem chat.')),
      );
    }
    return Scaffold(
      appBar: AppBar(title: const Text('Chi tiết trò chuyện')),
      body: FutureBuilder<AiConversationDetail>(
        key: ValueKey('$accountId:$conversationId'),
        future: ref.read(aiRepositoryProvider).getConversation(conversationId),
        builder: (context, snapshot) {
          if (snapshot.connectionState == ConnectionState.waiting) {
            return const Center(child: CircularProgressIndicator());
          }
          if (snapshot.hasError) {
            return const Center(child: Text('Không thể tải cuộc trò chuyện.'));
          }
          final conversation = snapshot.data!;
          return ListView.builder(
            padding: const EdgeInsets.all(16),
            itemCount: conversation.messages.length,
            itemBuilder: (context, index) {
              final message = conversation.messages[index];
              final isUser = message.sender == AiMessageSender.user;
              final payload = message.assistantPayload;
              return Align(
                alignment: isUser
                    ? Alignment.centerRight
                    : Alignment.centerLeft,
                child: Container(
                  constraints: const BoxConstraints(maxWidth: 520),
                  margin: const EdgeInsets.only(bottom: 10),
                  padding: const EdgeInsets.all(12),
                  decoration: BoxDecoration(
                    color: isUser
                        ? Theme.of(context).colorScheme.primaryContainer
                        : Theme.of(context).colorScheme.surfaceContainerHigh,
                    borderRadius: BorderRadius.circular(14),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(message.text),
                      if (message.proposal case final proposal?) ...[
                        const SizedBox(height: 8),
                        Container(
                          width: double.infinity,
                          padding: const EdgeInsets.all(9),
                          decoration: BoxDecoration(
                            color: Theme.of(
                              context,
                            ).colorScheme.surfaceContainer,
                            borderRadius: BorderRadius.circular(10),
                          ),
                          child: Text(
                            switch (proposal.status) {
                              ProposalStatus.applied =>
                                'Đề xuất đã được áp dụng',
                              ProposalStatus.dismissed =>
                                'Đề xuất đã được bỏ qua',
                              ProposalStatus.pending =>
                                'Đề xuất đang chờ xử lý',
                            },
                            style: const TextStyle(
                              fontWeight: FontWeight.w700,
                              fontSize: 12,
                            ),
                          ),
                        ),
                      ],
                      if (payload != null &&
                          payload.evidenceIds.isNotEmpty) ...[
                        const SizedBox(height: 8),
                        Text(
                          'Dựa trên: ${payload.evidenceIds.join(' • ')}',
                          style: Theme.of(context).textTheme.labelSmall,
                        ),
                      ],
                      if (payload != null &&
                          payload.followUpQuestions.isNotEmpty) ...[
                        const SizedBox(height: 8),
                        ...payload.followUpQuestions.map(
                          (question) => Padding(
                            padding: const EdgeInsets.only(top: 3),
                            child: Text(
                              '• $question',
                              style: Theme.of(context).textTheme.labelMedium,
                            ),
                          ),
                        ),
                      ],
                    ],
                  ),
                ),
              );
            },
          );
        },
      ),
    );
  }
}
